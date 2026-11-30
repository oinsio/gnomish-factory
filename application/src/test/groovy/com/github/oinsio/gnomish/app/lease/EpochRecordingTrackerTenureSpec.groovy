package com.github.oinsio.gnomish.app.lease

import com.github.oinsio.gnomish.app.port.tracker.ClaimResult
import com.github.oinsio.gnomish.app.port.tracker.HeartbeatResult
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import spock.lang.Specification

/**
 * FR13, D16 of harden-verification-integrity (crash-consistency item 13): {@link
 * EpochRecordingTracker} ends a tenure by its identity — the epoch the book held when the call went
 * out — never by the task id alone. A beat's answer can come back after this instance re-claimed the
 * task (the former run's end and the re-claim both land while the call is in flight); a
 * {@code ClaimGone} about the former tenure must then leave the present one in the book, which is
 * what every box creation of the present tenure stamps from. The in-flight window is made here by
 * the delegate's own answer, so no scheduling order is assumed.
 */
class EpochRecordingTrackerTenureSpec extends Specification {

    static final TaskRef REF = new TaskRef('PROJ-1')
    static final ClaimEpoch FORMER = new ClaimEpoch(41)
    static final ClaimEpoch PRESENT = new ClaimEpoch(42)

    def delegate = Mock(Tracker)
    def book = new ClaimEpochBook()
    def tracker = new EpochRecordingTracker(delegate, book)

    /** What happens while the call is in flight: the former run ends its tenure, the feed re-claims. */
    private void reclaimMidCall() {
        book.ended(REF.id(), FORMER)
        tracker.claim(REF, 'gnomish-a-1')
    }

    def setup() {
        delegate.claim(REF, 'gnomish-a-1') >>> [
            new ClaimResult.Acquired(FORMER),
            new ClaimResult.Acquired(PRESENT)
        ]
        tracker.claim(REF, 'gnomish-a-1')
    }

    def "FR13, D16: a ClaimGone of the former tenure that lands after the re-claim leaves the present tenure"() {
        given:
        delegate.heartbeat(REF, 'progress') >> {
            reclaimMidCall()
            new HeartbeatResult.ClaimGone()
        }

        when:
        def answer = tracker.heartbeat(REF, 'progress')

        then: 'the answer reaches the caller, and the present tenure is still recorded'
        answer instanceof HeartbeatResult.ClaimGone
        book.epochFor(REF.id()) == Optional.of(PRESENT)
    }

    def "FR13, D16: a ClaimGone of the present tenure still ends it"() {
        given:
        delegate.heartbeat(REF, 'progress') >> new HeartbeatResult.ClaimGone()

        when:
        tracker.heartbeat(REF, 'progress')

        then:
        book.epochFor(REF.id()).isEmpty()
    }

    def "FR13, D16: a release of the former tenure that returns after the re-claim leaves the present tenure"() {
        given:
        delegate.release(REF) >> { reclaimMidCall() }

        when:
        tracker.release(REF)

        then:
        book.epochFor(REF.id()) == Optional.of(PRESENT)
    }

    def "FR13, D16: a beat that went out with no recorded tenure ends nothing"() {
        given: 'the tenure already ended; the call goes out with no epoch in the book'
        book.ended(REF.id(), FORMER)
        delegate.heartbeat(REF, 'progress') >> {
            tracker.claim(REF, 'gnomish-a-1')
            new HeartbeatResult.ClaimGone()
        }

        when:
        tracker.heartbeat(REF, 'progress')

        then: 'the tenure issued while the call was in flight stays'
        book.epochFor(REF.id()) == Optional.of(PRESENT)
    }
}
