package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.lease.EpochRecordingTracker
import com.github.oinsio.gnomish.app.port.tracker.ClaimResult
import com.github.oinsio.gnomish.app.port.tracker.HeartbeatResult
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import spock.lang.Specification

/**
 * FR11, FR13, D16 of harden-verification-integrity, on real threads: the heartbeat thread's beat of
 * a former tenure is in flight while the slot thread ends that tenure and the feed re-claims the task
 * for this instance. The beat's late {@code ClaimGone} must not end the present tenure: the box the
 * present tenure creates next is stamped with its epoch, not refused. The order is made by latches,
 * never assumed — the beat is parked inside the tracker call until the re-claim has landed.
 */
class LateBeatTenureStampSpec extends Specification {

    static final TaskRef REF = new TaskRef('T-1')
    static final ClaimEpoch FORMER = new ClaimEpoch(41)
    static final ClaimEpoch PRESENT = new ClaimEpoch(42)
    static final BoxName BOX = BoxNames.name('k1', ObjectRole.MAIN_BOX)

    def book = new ClaimEpochBook()
    def inFlight = new CountDownLatch(1)
    def answer = new CountDownLatch(1)
    def delegate = Stub(Tracker) {
        claim(REF, 'gnomish-a-1') >>> [
            new ClaimResult.Acquired(FORMER),
            new ClaimResult.Acquired(PRESENT)
        ]
        heartbeat(REF, _) >> {
            inFlight.countDown()
            assert answer.await(10, TimeUnit.SECONDS)
            new HeartbeatResult.ClaimGone()
        }
    }
    def tracker = new EpochRecordingTracker(delegate, book)
    def ownership = RunOwnership.of(OwnershipMode.TRACKED, 'proj-1', StampFixture.INSTANCE, REF.id(), book)

    def "FR13, D16: a former tenure's ClaimGone landing after the re-claim leaves the present tenure's stamp accepted"() {
        given: 'the former tenure is held and its beat is in flight on the heartbeat thread'
        tracker.claim(REF, 'gnomish-a-1')
        def beat = CompletableFuture.supplyAsync {
            tracker.heartbeat(REF, 'progress')
        }
        assert inFlight.await(10, TimeUnit.SECONDS)

        when: 'the former run ends its tenure, the feed re-claims, then the late answer lands'
        book.ended(REF.id(), FORMER)
        tracker.claim(REF, 'gnomish-a-1')
        answer.countDown()
        def late = beat.get(10, TimeUnit.SECONDS)

        then: 'the present tenure is still the book\'s, and its next box is stamped with it'
        late instanceof HeartbeatResult.ClaimGone
        book.epochFor(REF.id()) == Optional.of(PRESENT)
        ownership.stampFor(BOX, ObjectRole.MAIN_BOX).epoch() == Optional.of(PRESENT)
    }

    def "FR13, D16: a ClaimGone of the present tenure still ends it, and its next box is refused"() {
        given:
        tracker.claim(REF, 'gnomish-a-1')
        answer.countDown()

        when:
        CompletableFuture.supplyAsync {
            tracker.heartbeat(REF, 'progress')
        }.get(10, TimeUnit.SECONDS)
        ownership.stampFor(BOX, ObjectRole.MAIN_BOX)

        then:
        book.epochFor(REF.id()).isEmpty()
        thrown(IllegalStateException)
    }
}
