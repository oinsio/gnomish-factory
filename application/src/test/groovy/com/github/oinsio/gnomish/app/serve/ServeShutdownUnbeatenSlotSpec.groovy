package com.github.oinsio.gnomish.app.serve

import com.github.oinsio.gnomish.app.TrackerTaskFixtures
import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.lease.ClaimLossFlag
import com.github.oinsio.gnomish.app.port.tracker.InstanceId
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.app.take.RevocationCheckingAttemptPersistence
import com.github.oinsio.gnomish.app.take.RevocationDetectedException
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.port.AttemptPersistence
import java.time.Duration

/**
 * FR11 of add-factory-serve; FR13, D16 of harden-verification-integrity: a slot whose claim is
 * issued and assigned ({@code FeedCycle.claimOrAbandon}) but whose run has not yet registered its
 * beat ({@code TakeClaimAndWork.dispatchAfterClaim} registers after {@code fetchTask}) holds no
 * captured epoch. The shutdown then writes the stop under the epoch the tenure book recorded at the
 * claim — the same tenure the run's round-boundary check reads when it is built — so the run still
 * stops at its first boundary instead of running out the grace window.
 */
class ServeShutdownUnbeatenSlotSpec extends ServeShutdownSpecBase {

    private static final ClaimEpoch CLAIMED = new ClaimEpoch(7)
    private static final InstanceId INSTANCE = new InstanceId('gnomish', 'ab12cd')
    private static final TaskState STATE = StartStates.at('implement')
    private static final ToolTrace TRACE = new ToolTrace(new AttemptKey(A.id(), 'implement', 0), [])

    def ledger = new SlotLedger(1, new VirtualClock())
    def flag = new ClaimLossFlag()
    def book = new ClaimEpochBook()

    def setup() {
        ledger.acquire()
        ledger.assign(A)
    }

    def cleanup() {
        ledger.release(A)
    }

    private ServeShutdown shutdownCapturing(Optional<ClaimEpoch> captured) {
        new ServeShutdown(ledger, tenureOf(flag, captured), book, Duration.ofMillis(20), new RecordingKiller(), inertLoops())
    }

    def "FR11, D16: a slot not yet beating is stopped under the epoch the book recorded at its claim"() {
        given: 'the claim recorded its epoch; the run has not registered its beat'
        book.issued(A.id(), CLAIMED)

        when:
        shutdownCapturing(Optional.empty()).shutdown(null)

        then:
        flag.isLost(A, CLAIMED)
        flag.reason(A, CLAIMED) == ServeShutdown.SHUTDOWN_REASON
    }

    def "FR11, D16: the run's round-boundary check, built over the same book, stops on that loss"() {
        given:
        book.issued(A.id(), CLAIMED)
        AttemptPersistence delegate = Mock()
        Tracker tracker = Stub() {
            fetchTask(A) >> TrackerTaskFixtures.taskWith(A, new TrackerTaskState.Working(INSTANCE.value()))
        }
        def check = new RevocationCheckingAttemptPersistence(delegate, tracker, A, INSTANCE, flag, book)

        when:
        shutdownCapturing(Optional.empty()).shutdown(null)
        check.persist(A.id(), STATE, TRACE)

        then: 'the round is durable first, then the boundary stops with the shutdown reason'
        1 * delegate.persist(A.id(), STATE, TRACE)
        def revoked = thrown(RevocationDetectedException)
        revoked.message.contains(ServeShutdown.SHUTDOWN_REASON)
    }

    def "D16: an epoch the beat captured wins over the book"() {
        given:
        book.issued(A.id(), new ClaimEpoch(8))

        when:
        shutdownCapturing(Optional.of(CLAIMED)).shutdown(null)

        then:
        flag.isLost(A, CLAIMED)
        !flag.isLost(A, new ClaimEpoch(8))
    }

    def "D16: a slot with no captured epoch and none in the book is flagged under no tenure"() {
        when:
        shutdownCapturing(Optional.empty()).shutdown(null)

        then:
        !flag.isLost(A, CLAIMED)
        !flag.isLost(A, EPOCH)
    }
}
