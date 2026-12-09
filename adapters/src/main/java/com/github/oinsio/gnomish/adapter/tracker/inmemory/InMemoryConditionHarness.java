package com.github.oinsio.gnomish.adapter.tracker.inmemory;

import com.github.oinsio.gnomish.app.port.tracker.ConditionRef;
import com.github.oinsio.gnomish.app.port.tracker.StateLabels;

/**
 * Test-support companion to {@link InMemoryTracker} for its condition tasks, beside {@link
 * InMemoryTrackerHarness} for its tasks: the acts a human performs on a condition task in the
 * tracker's own interface, outside the port (the seams of the condition links of the port contract
 * suite). Each touches nothing but the one condition task it names.
 *
 * <p>Implements FR10, FR15 of add-subscription-limit-gate.
 *
 * @param adapter the in-memory tracker whose condition tasks this harness edits
 */
public record InMemoryConditionHarness(InMemoryTracker adapter) {

    /** Simulates a human closing the condition task {@code ref} (FR10). */
    public void closeAsHuman(ConditionRef ref) {
        adapter.conditions.relabel(ref, ConditionItem::closed);
    }

    /** Simulates a human putting the ready state on the condition task {@code ref} (FR15). */
    public void putReadyState(ConditionRef ref) {
        adapter.conditions.relabel(ref, ConditionItem::wearingReady);
    }

    /**
     * Reads back the state labels the condition task {@code ref} wears, closed or not, for test
     * assertions only: the ready label a human put on it is a fact no port reading reports.
     */
    public StateLabels labels(ConditionRef ref) {
        return adapter.conditions.labels(ref);
    }
}
