package com.github.oinsio.gnomish.app.port.tracker.contract

import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.ClaimResult
import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity
import com.github.oinsio.gnomish.app.port.tracker.ReadyTask
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.engine.ModelScope

/**
 * The held marker's write, as every adapter performs it (tracker-port spec, "A claimed task can be
 * marked as held by a condition"): marking records which condition holds a claimed task, changes no
 * state, and is idempotent per claim tenure. The ready listing's held fact the marker produces is
 * pinned by the next link, {@link TrackerHeldFactContract}, over the seams and fixtures this class
 * owns.
 *
 * <p>No seam is new here. A released task is made ready again the way production returns it — the
 * reaper's {@code removeStaleClaim} ({@code TrackerReleaseContract}: a released task returns through
 * the reaper, never through the release itself) — which keeps the recorded history. A relabel alone
 * would not do: on an adapter whose release writes nothing (GitHub) the released claim stays live
 * until the reaper's boundary, so a later claim would lose to it and never be the claim the
 * scenario names. Reads are counted by {@link #taskReadsDuring}; the markers a task carries are
 * read through {@link #postedTexts}, the window onto the thread every adapter already offers.
 *
 * <p>Implements FR9, FR16, NFR-O2 of add-subscription-limit-gate.
 */
abstract class TrackerHeldMarkerContract extends TrackerConditionCloseContract {

    static final String NOTE = 'held by claude/default until 2026-12-09T15:00:00Z'

    /** The all-model condition of {@link #KEY}: the held identity most features mark. */
    static final ConditionIdentity HELD = new ConditionIdentity(KEY, ModelScope.ALL)

    /** A family condition of the same key: another limit, another identity (D20). */
    static final ConditionIdentity HELD_FABLE = new ConditionIdentity(KEY, new ModelScope(['fable', 'opus']))

    static ReadyTask entryOf(Tracker adapter, TaskRef ref) {
        adapter.listReady(10).find { it.ref() == ref }
    }

    /** A claimed task marked as held by {@code held}, its claim released, then ready again. */
    void markHeldAndReturn(Tracker adapter, TaskRef ref, ConditionIdentity held = HELD) {
        adapter.markHeld(ref, held, NOTE)
        releaseAndReturn(adapter, ref)
    }

    /**
     * A ready task claimed by {@code holder} through the port, so the claim is one the adapter
     * recorded itself and the reaper can later remove (as {@code TrackerReleaseContract} seeds it).
     */
    void claimedBy(Tracker adapter, TaskRef ref, String holder) {
        seedTask(adapter, ref, new TrackerTaskState.Ready(), AbortFacts.none())
        assert adapter.claim(ref, holder) instanceof ClaimResult.Acquired
    }

    /** The texts on {@code ref}'s thread that carry the held marker's {@link #NOTE}. */
    List<String> heldMarkersOf(Tracker adapter, TaskRef ref) {
        postedTexts(adapter, ref).findAll { it.contains(NOTE) }
    }

    /** The claim released, and the task returned to Ready by the reaper's removal of it. */
    static void releaseAndReturn(Tracker adapter, TaskRef ref) {
        adapter.release(ref)
        adapter.removeStaleClaim(ref, claimFactsOf(adapter, ref))
    }

    // FR9, NFR-O2: the marker is a note, never a transition ("Marking changes no state")
    def "marking a claimed task as held changes no state"() {
        given:
        def tracker = arrange()
        assumeProducible(tracker, 'Tracker', 'held marker state fixture')
        def adapter = tracker.get()
        def ref = new TaskRef('fixture:held-state')
        seedWorkingWithClaim(adapter, ref, 'instance-a')
        def abortFacts = adapter.fetchTask(ref).abortFacts()

        when:
        adapter.markHeld(ref, HELD, NOTE)

        then: 'still Working under the same holder, with the same abort facts'
        def after = adapter.fetchTask(ref)
        after.state() == new TrackerTaskState.Working('instance-a')
        after.abortFacts() == abortFacts
    }

    // FR9, NFR-R1: the marker is idempotent per claim tenure ("Recording twice equals recording
    //     once" of lifecycle/provider-conditions rests on it)
    def "marking a claimed task as held twice under one claim leaves one held marker"() {
        given: 'a claimed task marked as held once'
        def tracker = arrange()
        assumeProducible(tracker, 'Tracker', 'held marker idempotence fixture')
        def adapter = tracker.get()
        def ref = new TaskRef('fixture:held-twice')
        claimedBy(adapter, ref, 'instance-a')
        adapter.markHeld(ref, HELD, NOTE)

        expect:
        heldMarkersOf(adapter, ref).size() == 1

        when: 'the same hold is marked again under the same claim'
        adapter.markHeld(ref, HELD, NOTE)

        then: 'the thread still carries one held marker'
        heldMarkersOf(adapter, ref).size() == 1

        when: 'its claim released and the task ready again'
        releaseAndReturn(adapter, ref)

        then: 'the held fact is the one marker left'
        entryOf(adapter, ref).heldBy() == HELD
    }
}
