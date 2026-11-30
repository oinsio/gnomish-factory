package com.github.oinsio.gnomish.app.lease

import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import spock.lang.Specification

/**
 * ClaimLossFlag, the cross-thread hand-off for a lost claim (design D7, FR8): the beat thread
 * records a lost claim through the {@link ClaimLostSink} seam, the take run polls it at each
 * round boundary. These specs pin the flag's contract — records, reads back, latches, is
 * keyed per tenure (task and claim epoch), and is safe under concurrent set/read.
 *
 * FR8 of add-claim-heartbeat; FR13 of harden-verification-integrity.
 */
class ClaimLossFlagSpec extends Specification {

    private static final TaskRef A = new TaskRef('github:o/r#1')
    private static final TaskRef B = new TaskRef('github:o/r#2')
    private static final ClaimEpoch E1 = new ClaimEpoch(1)
    private static final ClaimEpoch E2 = new ClaimEpoch(2)

    private final ClaimLossFlag flag = new ClaimLossFlag()

    // FR8: a fresh flag reports no claim lost — the run proceeds while nothing is flagged.
    def "a fresh flag reports no claim lost"() {
        expect:
        !flag.isLost(A, E1)
    }

    // FR8: claimLost records the loss so a later boundary poll reads it back as lost.
    def "claimLost records the loss and isLost reads it back"() {
        when:
        flag.claimLost(A, E1)

        then:
        flag.isLost(A, E1)
    }

    // FR8: the flag is keyed per task — a loss for one claim never flags another.
    def "a loss for one task does not flag another"() {
        when:
        flag.claimLost(A, E1)

        then:
        flag.isLost(A, E1)
        !flag.isLost(B, E1)
    }

    // FR13 of harden-verification-integrity (D16): a record belongs to one tenure — a loss
    //     recorded under a former epoch is not read by the tenure that replaced it, and the
    //     present tenure's own loss is.
    def "a loss recorded under one epoch is not read under another epoch of the same task"() {
        when:
        flag.claimLost(A, E1, 'daemon shutting down (signal)')

        then:
        flag.isLost(A, E1)
        !flag.isLost(A, E2)
        flag.reason(A, E2) == 'claim marker gone (heartbeat reported loss)'

        when: 'the later tenure is lost too'
        flag.claimLost(A, E2)

        then: 'each tenure keeps its own reason'
        flag.isLost(A, E2)
        flag.reason(A, E1) == 'daemon shutting down (signal)'
        flag.reason(A, E2) == 'claim marker gone (heartbeat reported loss)'
    }

    // FR8: recording is idempotent and latching — a claim once gone stays flagged.
    def "the flag latches: a second claimLost leaves it set"() {
        when:
        flag.claimLost(A, E1)
        flag.claimLost(A, E1)

        then:
        flag.isLost(A, E1)
    }

    // FR8: an unflagged ref answers the default reason (never actually surfaces in practice —
    //     callers only consult reason() after isLost() has already answered true).
    def "an unflagged ref answers the default reason"() {
        expect:
        flag.reason(A, E1) == 'claim marker gone (heartbeat reported loss)'
    }

    // FR8: claimLost(ref) with no explicit reason records the default reason.
    def "claimLost with no explicit reason records the default reason"() {
        when:
        flag.claimLost(A, E1)

        then:
        flag.reason(A, E1) == 'claim marker gone (heartbeat reported loss)'
    }

    // FR11, D9 of add-factory-serve: the SIGTERM shutdown sequence flags a claim lost with an
    //     explicit, accurate reason instead of the heartbeat's generic wording.
    def "claimLost with an explicit reason records and reads it back"() {
        when:
        flag.claimLost(A, E1, 'daemon shutting down (signal)')

        then:
        flag.isLost(A, E1)
        flag.reason(A, E1) == 'daemon shutting down (signal)'
    }

    // FR8, FR11: the flag latches on the FIRST reason recorded — a claim once flagged never
    //     changes its cause within a run, whether the second call supplies a reason or not.
    def "the first recorded reason sticks even if a later call supplies a different one"() {
        when:
        flag.claimLost(A, E1, 'daemon shutting down (signal)')
        flag.claimLost(A, E1)

        then:
        flag.reason(A, E1) == 'daemon shutting down (signal)'
    }

    // FR11: an explicit-reason flag for one task never leaks its reason onto another.
    def "an explicit reason for one task does not affect another"() {
        when:
        flag.claimLost(A, E1, 'daemon shutting down (signal)')
        flag.claimLost(B, E1)

        then:
        flag.reason(A, E1) == 'daemon shutting down (signal)'
        flag.reason(B, E1) == 'claim marker gone (heartbeat reported loss)'
    }

    // FR8: a beat thread may set the flag while the engine thread reads it — the set is
    //     always eventually visible to the reader across threads.
    def "a concurrent set is visible to a reader on another thread"() {
        given:
        def executor = Executors.newVirtualThreadPerTaskExecutor()
        def start = new CountDownLatch(1)

        when: 'one thread sets the flag while another awaits it'
        def setter = executor.submit({
            start.await()
            flag.claimLost(A, E1)
        })
        start.countDown()
        setter.get(2, TimeUnit.SECONDS)

        then: 'the reader on this thread observes the loss'
        flag.isLost(A, E1)

        cleanup:
        executor.shutdownNow()
    }
}
