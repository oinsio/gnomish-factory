package com.github.oinsio.gnomish.app.port.tracker.contract

import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.ClaimResult
import com.github.oinsio.gnomish.app.port.tracker.HumanReply
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import java.time.Instant

/**
 * Which comment is a human's reply: the property set of {@code collectDecisions} and {@code
 * acknowledgeDecision} in the {@link Tracker} port contract suite (tracker-port spec, "Decision
 * collection anchored to the last ack"). A reply answers the factory, so it stands after the first
 * park that follows the last decision ack, or after the task's first park when no ack exists.
 *
 * <p>Every property plays the thread through the port in the order production writes it (claim, park,
 * ack), and only the human's part goes through a seam. The replies' times say nothing about the
 * answer: {@link #PAST} and {@link #LATER} deliberately disagree with the thread's order in places.
 *
 * <p>Implements FR4, FR12 of add-tracker-port; FR10, FR11 of add-signal-transitions (design D26).
 */
abstract class TrackerDecisionContract extends TrackerReturnedFactContract {

    private static final Instant PAST = Instant.parse('2026-07-20T09:00:00Z')
    private static final Instant LATER = Instant.parse('2026-07-20T11:00:00Z')

    /** A tracker holding one Ready task nobody has worked yet. */
    private Tracker trackerWithReadyTask(TaskRef ref) {
        def tracker = arrange()
        assumeProducible(tracker, 'Tracker', 'decision collection fixture')
        seedTask(tracker.get(), ref, new TrackerTaskState.Ready(), AbortFacts.none())
        tracker.get()
    }

    private static void claimed(Tracker adapter, TaskRef ref) {
        assert adapter.claim(ref, 'instance-a') instanceof ClaimResult.Acquired
    }

    private static void claimedAndParked(Tracker adapter, TaskRef ref, String report) {
        claimed(adapter, ref)
        adapter.park(ref, ParkReason.ESCALATION, report)
    }

    /** The human's return of a parked task, and the claim that follows it. */
    private void returnedAndClaimed(Tracker adapter, TaskRef ref) {
        returnToReady(adapter, ref)
        claimed(adapter, ref)
    }

    // FR4, FR12: scenario "Ack consumes decisions"
    def "acknowledging a decision empties collectDecisions until a new reply is posted"() {
        given: 'a parked task a human answered and returned'
        def ref = new TaskRef('fixture:decision-ack')
        def adapter = trackerWithReadyTask(ref)
        claimedAndParked(adapter, ref, 'which plan?')
        def reply = new HumanReply('proceed with plan B', PAST)
        seedReply(adapter, ref, reply)
        returnedAndClaimed(adapter, ref)

        expect: 'the pending reply comes back before any ack'
        adapter.collectDecisions(ref) == [reply]

        when: 'the factory acknowledges the decision'
        adapter.acknowledgeDecision(ref, reply.body())

        then: 'a subsequent collection is empty: the ack consumed the reply'
        adapter.collectDecisions(ref).isEmpty()
    }

    // FR4, FR12: the runner replays human decisions in the order they were posted, so a single
    //     reply is not enough to pin the ordering guarantee down
    def "collectDecisions returns multiple pending replies in posting order"() {
        given: 'a parked task and three replies posted in sequence'
        def ref = new TaskRef('fixture:decision-order')
        def adapter = trackerWithReadyTask(ref)
        claimedAndParked(adapter, ref, 'which plan?')
        def replies = [
            new HumanReply('first answer', PAST),
            new HumanReply('second answer', PAST.plusSeconds(60)),
            new HumanReply('third answer', LATER)
        ]
        replies.each { seedReply(adapter, ref, it) }

        expect: 'all three come back in the order they were posted, none dropped or reordered'
        adapter.collectDecisions(ref) == replies
    }

    // FR4, FR12: scenario "Stale replies never resurface"
    def "collectDecisions never resurfaces a reply consumed by an earlier ack"() {
        given: 'a decision acknowledged, and the task parked on a new escalation'
        def ref = new TaskRef('fixture:stale-reply')
        def adapter = trackerWithReadyTask(ref)
        claimedAndParked(adapter, ref, 'which plan?')
        def stale = new HumanReply('first answer', PAST)
        seedReply(adapter, ref, stale)
        returnedAndClaimed(adapter, ref)
        adapter.acknowledgeDecision(ref, stale.body())
        adapter.park(ref, ParkReason.ESCALATION, 'and which database?')

        expect: 'the new park brings nothing back'
        adapter.collectDecisions(ref).isEmpty()

        when: 'a new human reply is posted after it'
        def fresh = new HumanReply('second answer', LATER)
        seedReply(adapter, ref, fresh)

        then: 'collection returns only the fresh reply, never the acknowledged stale one'
        adapter.collectDecisions(ref) == [fresh]
    }

    // D26 of add-signal-transitions: scenario "A comment posted before the first park is no reply"
    def "a comment posted before the first park is no reply"() {
        given: 'a human commented on the task before the factory turned to anyone'
        def ref = new TaskRef('fixture:comment-before-park')
        def adapter = trackerWithReadyTask(ref)
        seedReply(adapter, ref, new HumanReply('this looks like a duplicate of #90', LATER))

        when: 'the factory parks the task for the first time'
        claimedAndParked(adapter, ref, 'which plan?')

        then:
        adapter.collectDecisions(ref).isEmpty()

        when: 'the human answers the park'
        def reply = new HumanReply('proceed with plan B', PAST)
        seedReply(adapter, ref, reply)

        then: 'the answer is the only reply'
        adapter.collectDecisions(ref) == [reply]
    }

    // D26 of add-signal-transitions: scenario "A task that was never parked has no reply"
    def "a task that was never parked has no reply"() {
        given:
        def ref = new TaskRef('fixture:never-parked')
        def adapter = trackerWithReadyTask(ref)
        seedReply(adapter, ref, new HumanReply('please hurry', PAST))
        claimed(adapter, ref)
        adapter.postNote(ref, 'a note is no park')
        seedReply(adapter, ref, new HumanReply('how is it going?', LATER))

        expect:
        adapter.collectDecisions(ref).isEmpty()
    }

    // D25, D26 of add-signal-transitions: scenario "A reply survives a second park". A refused reply
    //     is followed by a park and no ack, and the next return must still find it
    def "a reply survives a second park that no ack precedes"() {
        given:
        def ref = new TaskRef('fixture:second-park')
        def adapter = trackerWithReadyTask(ref)
        claimedAndParked(adapter, ref, 'approve the checkpoint?')
        def refused = new HumanReply('Signal:mistyped', PAST)
        seedReply(adapter, ref, refused)
        returnedAndClaimed(adapter, ref)

        when: 'the factory parks the task again without an ack'
        adapter.park(ref, ParkReason.ESCALATION, 'that line gives no signal')

        then:
        adapter.collectDecisions(ref) == [refused]

        when: 'the human posts a corrected reply'
        def corrected = new HumanReply('go on', LATER)
        seedReply(adapter, ref, corrected)

        then: 'it follows the refused one'
        adapter.collectDecisions(ref) == [refused, corrected]
    }

    // D26 of add-signal-transitions: scenario "A comment between an ack and the next park is no reply"
    def "a comment between an ack and the next park is no reply"() {
        given: 'a decision was acknowledged, and a human comments while the task runs'
        def ref = new TaskRef('fixture:comment-while-running')
        def adapter = trackerWithReadyTask(ref)
        claimedAndParked(adapter, ref, 'which plan?')
        def consumed = new HumanReply('plan B', PAST)
        seedReply(adapter, ref, consumed)
        returnedAndClaimed(adapter, ref)
        adapter.acknowledgeDecision(ref, consumed.body())
        seedReply(adapter, ref, new HumanReply('plan B looks good so far', LATER))

        expect: 'the running task has no reply'
        adapter.collectDecisions(ref).isEmpty()

        when: 'the factory parks the task, and a human replies after that park'
        adapter.park(ref, ParkReason.CHECKPOINT, 'approve the checkpoint?')
        def reply = new HumanReply('go on', LATER.plusSeconds(60))
        seedReply(adapter, ref, reply)

        then:
        adapter.collectDecisions(ref) == [reply]
    }
}
