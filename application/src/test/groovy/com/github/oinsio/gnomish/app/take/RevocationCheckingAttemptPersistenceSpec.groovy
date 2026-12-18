package com.github.oinsio.gnomish.app.take

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.TrackerTaskFixtures
import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.lease.ClaimLossFlag
import com.github.oinsio.gnomish.app.port.tracker.InstanceId
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.port.AttemptPersistence
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import spock.lang.Specification

/**
 * FR15, D2 of add-tracker-port: the round-boundary revocation check that decorates the engine's
 * AttemptPersistence port. The delegate's persist always runs first (the round is durable before
 * revocation can even be checked); then one fetchTask decides "still ours and alive" — Working
 * held by this instance is the only pass, everything else throws RevocationDetectedException.
 */
class RevocationCheckingAttemptPersistenceSpec extends Specification {

    private static final TaskRef REF = new TaskRef('PROJ-1')
    private static final InstanceId INSTANCE = new InstanceId('gnomish', 'ab12cd')
    private static final TaskState STATE = StartStates.at('implement')
    private static final ToolTrace TRACE = new ToolTrace(new AttemptKey('PROJ-1', 'implement', 0), [])
    private static final ClaimEpoch EPOCH = new ClaimEpoch(1)

    /** The run's tenure book: this task held under {@link #EPOCH} (design D16 of harden-verification-integrity). */
    private final ClaimEpochBook book = new ClaimEpochBook()

    def setup() {
        book.issued(REF.id(), EPOCH)
    }

    private AttemptPersistence delegate = Mock()
    private Tracker tracker = Mock()
    private RevocationCheckingAttemptPersistence persistence =
    new RevocationCheckingAttemptPersistence(delegate, tracker, REF, INSTANCE, new ClaimLossFlag(), book)

    def "persist delegates first, then passes when the task is still Working held by this instance"() {
        given:
        tracker.fetchTask(REF) >> TrackerTaskFixtures.taskWith(REF, new TrackerTaskState.Working(INSTANCE.value()))

        when:
        persistence.persist('PROJ-1', STATE, TRACE)

        then:
        1 * delegate.persist('PROJ-1', STATE, TRACE)
        noExceptionThrown()

        and: 'revocation() stays empty — no revocation was ever detected'
        persistence.revocation().isEmpty()
    }

    def "persist throws RevocationDetectedException when the task is Gone"() {
        given:
        tracker.fetchTask(REF) >> TrackerTaskFixtures.taskWith(REF, new TrackerTaskState.Gone())

        when:
        persistence.persist('PROJ-1', STATE, TRACE)

        then:
        1 * delegate.persist('PROJ-1', STATE, TRACE)
        def ex = thrown(RevocationDetectedException)
        ex.message.contains('PROJ-1')
        ex.message.contains('task closed or nonexistent')

        and: 'the same exception is recorded on the instance for a caller to query after engine.run(...) returns'
        persistence.revocation().isPresent()
        persistence.revocation().get() == ex
    }

    def "a Gone closure reason is folded into the revocation context"() {
        given:
        tracker.fetchTask(REF) >> TrackerTaskFixtures.taskWith(REF, new TrackerTaskState.Gone('completed'))

        when:
        persistence.persist('PROJ-1', STATE, TRACE)

        then:
        1 * delegate.persist('PROJ-1', STATE, TRACE)
        def ex = thrown(RevocationDetectedException)
        ex.message.contains('task closed or nonexistent (completed)')
    }

    def "persist throws RevocationDetectedException when the claim is held by another instance"() {
        given:
        tracker.fetchTask(REF) >> TrackerTaskFixtures.taskWith(REF, new TrackerTaskState.Working('other-instance-xyz'))

        when:
        persistence.persist('PROJ-1', STATE, TRACE)

        then:
        1 * delegate.persist('PROJ-1', STATE, TRACE)
        def ex = thrown(RevocationDetectedException)
        ex.message.contains('claim held by another instance (other-instance-xyz)')
    }

    def "persist throws RevocationDetectedException when the task was parked by a human"() {
        given:
        tracker.fetchTask(REF) >> TrackerTaskFixtures.taskWith(REF, new TrackerTaskState.AwaitingHuman(ParkReason.ESCALATION))

        when:
        persistence.persist('PROJ-1', STATE, TRACE)

        then:
        def ex = thrown(RevocationDetectedException)
        ex.message.contains('task parked awaiting human (ESCALATION)')
    }

    def "persist throws RevocationDetectedException when the task was released back to Ready"() {
        given:
        tracker.fetchTask(REF) >> TrackerTaskFixtures.taskWith(REF, new TrackerTaskState.Ready())

        when:
        persistence.persist('PROJ-1', STATE, TRACE)

        then:
        def ex = thrown(RevocationDetectedException)
        ex.message.contains('task released back to ready')
    }

    def "persist throws RevocationDetectedException when the task is already Finished"() {
        given:
        tracker.fetchTask(REF) >> TrackerTaskFixtures.taskWith(REF, new TrackerTaskState.Finished())

        when:
        persistence.persist('PROJ-1', STATE, TRACE)

        then:
        def ex = thrown(RevocationDetectedException)
        ex.message.contains('task already finished')
    }

    def "the revocation check runs only after the delegate persist completes"() {
        given: 'the delegate throws — the round itself failed to persist durably'
        delegate.persist(_ as String, _ as TaskState, _ as ToolTrace) >> {
            throw new RuntimeException('disk full')
        }

        when:
        persistence.persist('PROJ-1', STATE, TRACE)

        then: 'the delegate failure propagates unchanged and fetchTask is never reached'
        def ex = thrown(RuntimeException)
        ex.message == 'disk full'
        0 * tracker.fetchTask(*_)
    }

    // Scenario: tracker/tracker-take / First durable round records progress
    def "the first persist call records progress exactly once"() {
        given:
        tracker.fetchTask(REF) >> TrackerTaskFixtures.taskWith(REF, new TrackerTaskState.Working(INSTANCE.value()))

        when:
        persistence.persist('PROJ-1', STATE, TRACE)

        then:
        1 * tracker.recordProgress(REF)
    }

    // Scenario: tracker/tracker-take / Later rounds do not re-emit within the same claim
    def "a second and third persist call do not re-emit progress"() {
        given:
        tracker.fetchTask(REF) >> TrackerTaskFixtures.taskWith(REF, new TrackerTaskState.Working(INSTANCE.value()))

        when: 'three rounds of the same run persist in sequence'
        persistence.persist('PROJ-1', STATE, TRACE)
        persistence.persist('PROJ-1', STATE, TRACE)
        persistence.persist('PROJ-1', STATE, TRACE)

        then: 'the progress marker is emitted once for the whole run, not once per round'
        1 * tracker.recordProgress(REF)
    }

    // FR8, D7 of add-claim-heartbeat: a beat that already proved the claim gone sets the flag; at
    // the next round boundary the flag consult throws the same RevocationDetectedException — before
    // the fetchTask read and before recordProgress, so no further tracker state is written.
    def "a set claim-loss flag revokes at the boundary before the fetchTask read"() {
        given: 'the heartbeat flagged this task lost'
        def flag = new ClaimLossFlag()
        flag.claimLost(REF, EPOCH)
        def guarded = new RevocationCheckingAttemptPersistence(delegate, tracker, REF, INSTANCE, flag, book)

        when:
        guarded.persist('PROJ-1', STATE, TRACE)

        then: 'the round is still made durable first'
        1 * delegate.persist('PROJ-1', STATE, TRACE)

        and: 'a revocation is thrown and recorded, naming the heartbeat-detected loss'
        def ex = thrown(RevocationDetectedException)
        ex.message.contains('PROJ-1')
        ex.message.contains('claim marker gone (heartbeat reported loss)')
        guarded.revocation().isPresent()
        guarded.revocation().get() == ex

        and: 'no further tracker state is written for a task that is no longer ours (FR8)'
        0 * tracker.recordProgress(*_)
        0 * tracker.fetchTask(*_)
    }

    // FR11, D9 of add-factory-serve: a flag set with an explicit reason (the SIGTERM shutdown
    // sequence's call) surfaces that exact reason in the revocation, not the heartbeat's generic
    // "claim marker gone" wording — proving message accuracy for a graceful stop, not a real loss.
    def "a claim-loss flag set with an explicit reason surfaces that reason in the revocation"() {
        given: 'the shutdown sequence flagged this task stopped, not the heartbeat'
        def flag = new ClaimLossFlag()
        flag.claimLost(REF, EPOCH, 'daemon shutting down (signal)')
        def guarded = new RevocationCheckingAttemptPersistence(delegate, tracker, REF, INSTANCE, flag, book)

        when:
        guarded.persist('PROJ-1', STATE, TRACE)

        then:
        1 * delegate.persist('PROJ-1', STATE, TRACE)
        def ex = thrown(RevocationDetectedException)
        ex.message.contains('PROJ-1')
        ex.message.contains('daemon shutting down (signal)')
        !ex.message.contains('claim marker gone')
        guarded.revocation().get() == ex
    }

    // FR8, D7: an empty flag never trips — the boundary decision reduces to the fetchTask check.
    def "an unset claim-loss flag leaves the fetchTask check as the sole boundary decision"() {
        given:
        def guarded = new RevocationCheckingAttemptPersistence(delegate, tracker, REF, INSTANCE, new ClaimLossFlag(), book)
        tracker.fetchTask(REF) >> TrackerTaskFixtures.taskWith(REF, new TrackerTaskState.Working(INSTANCE.value()))

        when:
        guarded.persist('PROJ-1', STATE, TRACE)

        then: 'the round passes normally — the fetchTask read still runs and records progress'
        1 * delegate.persist('PROJ-1', STATE, TRACE)
        1 * tracker.recordProgress(REF)
        noExceptionThrown()
        guarded.revocation().isEmpty()
    }

    // Scenario: tracker/tracker-take / A progress-record failure never fails the run
    def "a recordProgress throw is swallowed and the round proceeds as if it succeeded"() {
        given:
        tracker.fetchTask(REF) >> TrackerTaskFixtures.taskWith(REF, new TrackerTaskState.Working(INSTANCE.value()))
        def logs = LogCaptureSupport.attach(ClaimBoundaryCheck)

        when:
        persistence.persist('PROJ-1', STATE, TRACE)

        // The throw is declared on the then-block interaction, not as a given-block stub: a
        // cardinality interaction in `then` takes precedence over an earlier stub for the same
        // call, so a stubbed response there would never fire and the catch would go undriven.
        then: 'the throw never surfaces — the revocation check still runs and passes normally'
        noExceptionThrown()
        1 * tracker.recordProgress(REF) >> {
            throw new RuntimeException('boom')
        }

        and: 'FR15 of harden-logging-observability: the unwritten marker (a later over-count) is a coded WARN naming the task'
        def event = logs.list.find {
            it.formattedMessage.startsWith(OperatorEvent.RECORD_PROGRESS_FAILED.head())
        }
        event != null
        event.level == Level.WARN
        event.formattedMessage.contains(REF.id())

        and: 'revocation() stays empty — a failed marker never turns into a revocation'
        persistence.revocation().isEmpty()

        when: 'a second round persists after the throwing first attempt'
        persistence.persist('PROJ-1', STATE, TRACE)

        then: 'the guard was set despite the throw — recordProgress is not attempted again'
        0 * tracker.recordProgress(REF)
        noExceptionThrown()

        cleanup:
        logs.detach()
    }

    // FR20 of migrate-verify-to-executor-contract (design D21): the pending write is bracketed by the
    // same judgement as the round's
    def "FR20: persistPending delegates first, then passes when the task is still ours"() {
        given:
        tracker.fetchTask(REF) >> TrackerTaskFixtures.taskWith(REF, new TrackerTaskState.Working(INSTANCE.value()))

        when:
        persistence.persistPending('PROJ-1', STATE)

        then:
        1 * delegate.persistPending('PROJ-1', STATE)
        noExceptionThrown()
        persistence.revocation().isEmpty()
    }

    def "FR20: a revocation found at a pending write is recorded, and no later write reaches the delegate"() {
        given:
        tracker.fetchTask(REF) >> TrackerTaskFixtures.taskWith(REF, new TrackerTaskState.Gone())

        when:
        persistence.persistPending('PROJ-1', STATE)

        then:
        1 * delegate.persistPending('PROJ-1', STATE)
        def found = thrown(RevocationDetectedException)
        persistence.revocation().get() == found

        when: 'a check\'s cannot-verify would close the round'
        persistence.persist('PROJ-1', STATE, TRACE)

        then: 'the write throws the recorded revocation before its delegate'
        0 * delegate.persist(*_)
        0 * tracker.fetchTask(_)
        def again = thrown(RevocationDetectedException)
        again.is(found)

        when:
        persistence.persistPending('PROJ-1', STATE)

        then:
        0 * delegate.persistPending(*_)
        thrown(RevocationDetectedException)
    }

    def "FR20: a frozen claim that is no longer ours writes no pending commit"() {
        given:
        def flag = new ClaimLossFlag()
        flag.claimUnconfirmed(REF)
        def frozen = new RevocationCheckingAttemptPersistence(delegate, tracker, REF, INSTANCE, flag, book)
        tracker.fetchTask(REF) >> TrackerTaskFixtures.taskWith(REF, new TrackerTaskState.Gone())

        when:
        frozen.persistPending('PROJ-1', STATE)

        then:
        0 * delegate.persistPending(*_)
        thrown(RevocationDetectedException)
        frozen.revocation().isPresent()
    }
}
