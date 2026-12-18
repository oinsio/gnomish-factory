package com.github.oinsio.gnomish.app.take

import com.github.oinsio.gnomish.app.TrackerTaskFixtures
import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.lease.ClaimLossFlag
import com.github.oinsio.gnomish.app.port.tracker.InstanceId
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.port.AttemptPersistence
import spock.lang.Specification

/**
 * FR13, D16 of harden-verification-integrity: the round boundary consults the claim-loss record
 * under the epoch of the tenure the run holds — the one its tenure book recorded when the run's
 * check was built — so a record of a former tenure of the same task is never read as the present
 * one's, while the present tenure's own loss still stops the run. Driven over the real book and the
 * real flag; the tracker answers "still ours" throughout, so only the record decides.
 */
class ClaimBoundaryTenureSpec extends Specification {

    private static final TaskRef REF = new TaskRef('PROJ-1')
    private static final InstanceId INSTANCE = new InstanceId('gnomish', 'ab12cd')
    private static final TaskState STATE = StartStates.at('implement')
    private static final ToolTrace TRACE = new ToolTrace(new AttemptKey('PROJ-1', 'implement', 0), [])
    private static final ClaimEpoch FORMER = new ClaimEpoch(1)
    private static final ClaimEpoch PRESENT = new ClaimEpoch(2)

    private final AttemptPersistence delegate = Mock()
    private final Tracker tracker = Stub() {
        fetchTask(REF) >> TrackerTaskFixtures.taskWith(REF, new TrackerTaskState.Working(INSTANCE.value()))
    }
    private final ClaimLossFlag flag = new ClaimLossFlag()
    private final ClaimEpochBook book = new ClaimEpochBook()

    private RevocationCheckingAttemptPersistence runCheck() {
        new RevocationCheckingAttemptPersistence(delegate, tracker, REF, INSTANCE, flag, book)
    }

    // Scenario: lifecycle/claim-heartbeat / A re-claimed task is not revoked by an old record
    def "a task re-claimed by the same instance passes its first round boundary over the former tenure's loss"() {
        given: 'the beat found the former tenure gone, and the task was claimed again'
        book.issued(REF.id(), FORMER)
        flag.claimLost(REF, FORMER)
        book.ended(REF.id(), FORMER)
        book.issued(REF.id(), PRESENT)
        def check = runCheck()

        when: 'the new tenure reaches its first round boundary'
        check.persist('PROJ-1', STATE, TRACE)

        then: 'the round is written and nothing is revoked'
        1 * delegate.persist('PROJ-1', STATE, TRACE)
        noExceptionThrown()
        check.revocation().isEmpty()
    }

    // Scenario: lifecycle/claim-heartbeat / A late beat of a former tenure is recorded under its own epoch
    def "a former tenure's loss recorded after the re-claimed run started is not read by its boundary"() {
        given: 'the new tenure is running when the former tenure\'s late answer lands'
        book.issued(REF.id(), PRESENT)
        def check = runCheck()
        flag.claimLost(REF, FORMER)

        when:
        check.persist('PROJ-1', STATE, TRACE)

        then:
        1 * delegate.persist('PROJ-1', STATE, TRACE)
        check.revocation().isEmpty()
    }

    // Scenario: lifecycle/claim-heartbeat / A loss of the present tenure still stops the run
    def "a loss of the present tenure stops the run at its next boundary, though the beat ended the book's entry"() {
        given: 'the run holds the present tenure'
        book.issued(REF.id(), PRESENT)
        def check = runCheck()

        and: 'the beat finds it gone: the recording tracker ends the entry, then the loss is recorded'
        book.ended(REF.id(), PRESENT)
        flag.claimLost(REF, PRESENT)

        when:
        check.persist('PROJ-1', STATE, TRACE)

        then: 'the round is durable first, then the boundary stops as revoked'
        1 * delegate.persist('PROJ-1', STATE, TRACE)
        def revoked = thrown(RevocationDetectedException)
        revoked.message.contains('claim marker gone (heartbeat reported loss)')
        check.revocation().get() == revoked
    }

    // D16: a check built with no tenure in the book (one already ended, a claimless run) consults
    //     no record; the tracker read after the write still judges the claim.
    def "a check built with no tenure recorded consults no loss record"() {
        given:
        flag.claimLost(REF, FORMER)
        def check = runCheck()

        when:
        check.persist('PROJ-1', STATE, TRACE)

        then:
        1 * delegate.persist('PROJ-1', STATE, TRACE)
        check.revocation().isEmpty()
    }
}
