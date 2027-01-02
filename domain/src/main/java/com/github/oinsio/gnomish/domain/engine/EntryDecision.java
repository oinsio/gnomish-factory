package com.github.oinsio.gnomish.domain.engine;

/**
 * What a stage is told about the decision that gave the signal of its {@link EntryReason} (design D13
 * as amended of add-signal-transitions). {@link EntryReading#of} is the one place that chooses the case.
 *
 * <p>Implements FR12 of add-signal-transitions.
 */
public sealed interface EntryDecision {

    /** No decision gave the signal: a round of the stage the task came from did. */
    record NotGiven() implements EntryDecision {}

    /**
     * The decision that gave the signal, which no later decision overruled.
     *
     * @param number its place in the task's full decision list, counted from one
     * @param decision the decision; its body is text the factory did not write
     */
    record Standing(int number, Decision decision) implements EntryDecision {}

    /**
     * The decision that gave the signal was overruled, so its text is not told.
     *
     * @param number the overruled decision's place in the task's full decision list, counted from one
     * @param overruledBy the place of the decision that overruled it, counted the same way
     */
    record Overruled(int number, int overruledBy) implements EntryDecision {}
}
