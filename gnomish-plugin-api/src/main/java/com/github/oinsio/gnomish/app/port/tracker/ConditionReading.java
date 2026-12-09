package com.github.oinsio.gnomish.app.port.tracker;

/**
 * What an adapter read from a condition task's record: the record as written, or the fact that it
 * could not be read (task 7.3, NFR-S1 of add-subscription-limit-gate). A condition task lives in a
 * medium a human may edit, so a record the adapter's parse refuses is listed rather than dropped:
 * the core decides that an unreadable record holds nothing and reports it once, and the adapter
 * never guesses a field.
 *
 * <p>Inert value data compared by content.
 *
 * <p>Implements FR16, NFR-S1 of add-subscription-limit-gate.
 */
public sealed interface ConditionReading {

    /**
     * The record parsed as the writer wrote it.
     *
     * @param record the record as written; never null
     */
    record Written(ConditionRecord record) implements ConditionReading {}

    /** The record could not be parsed; the condition task is still listed under its reference. */
    record Unreadable() implements ConditionReading {}
}
