package com.github.oinsio.gnomish.adapter.tracker.inmemory

import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef
import com.github.oinsio.gnomish.app.port.tracker.Designator
import com.github.oinsio.gnomish.app.port.tracker.TaskDesignators
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.util.function.Supplier

/**
 * The states the port contract suite needs the reference adapter in that no sequence of
 * {@link InMemoryTrackerHarness} operations names directly (FR3, FR4 of add-tracker-port; FR16 of
 * add-subscription-limit-gate): a working task with no claim or with a dead one, an index rewound
 * under a recorded thread, the port's classified designators set as the adapter's own fields, the
 * adapter's count of reads of one task, and a condition reference the adapter never minted. Each is
 * spelled in the reference adapter's own terms, under its own lock, so the contract spec that wires
 * the suite holds only the wiring.
 */
final class InMemoryContractSeeds {

    private final InMemoryTrackerHarness harness

    InMemoryContractSeeds(InMemoryTrackerHarness harness) {
        this.harness = harness
    }

    /** A working task with no claim: the reference adapter's working state carries no marker unless one is established. */
    void seedWorkingWithoutClaim(TaskRef ref) {
        harness.seed(ref, snapshot(ref), new TrackerTaskState.Working('instance-a'), AbortFacts.none())
    }

    /**
     * A working task whose claim is dead: a claim whose marker a release cleared while the task stays
     * working — both steps are the adapter's own port operations.
     */
    void seedWorkingWithDeadClaim(Tracker adapter, TaskRef ref, String holder) {
        harness.seed(ref, snapshot(ref), new TrackerTaskState.Ready(), AbortFacts.none())
        adapter.claim(ref, holder)
        adapter.release(ref)
    }

    /** A state edit under the tracker's own lock: the recorded thread stays as it was. */
    void rewindIndexToWorking(TaskRef ref) {
        def tracker = harness.adapter()
        tracker.withLock({
            ->
            tracker.store.get(ref).state(new TrackerTaskState.Working('instance-a'))
            null
        })
    }

    /**
     * The reference tracker has no labels and no native fields to derive candidates from, so its own
     * "representation" of them is the port's shared classification applied directly — which is
     * exactly the obligation every adapter carries: classify, never resolve.
     */
    void seedDesignatorCandidates(TaskRef ref, String kind, List<String> values) {
        harness.seedDesignators(ref, TaskDesignators.of(kind, Designator.classify(values)))
    }

    /**
     * A read of one task in memory is a lookup of one entry of the task map, which every port
     * operation makes through the adapter's one counted road.
     */
    int taskReadsDuring(Closure<?> action) {
        def tracker = harness.adapter()
        Supplier<Integer> reads = { -> tracker.lookup.reads() }
        int before = tracker.withLock(reads)
        action.call()
        tracker.withLock(reads) - before
    }

    /** The adapter mints condition-1 upwards, so condition-0 is spelled as its ids are and never minted. */
    static ConditionRef unknownConditionRef() {
        new ConditionRef('condition-0')
    }

    private static TaskSnapshot snapshot(TaskRef ref) {
        new TaskSnapshot(ref.id(), UntrustedText.tracker('fixture title'), UntrustedText.tracker('fixture body'))
    }
}
