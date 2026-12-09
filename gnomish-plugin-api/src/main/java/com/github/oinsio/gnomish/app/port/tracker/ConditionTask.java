package com.github.oinsio.gnomish.app.port.tracker;

/**
 * One entry of {@code listConditions}: an open condition task as the tracker holds it — its
 * reference, its record as written, and whether it has called a human (design D5, D6 of
 * add-subscription-limit-gate). Raw facts only: two entries of one {@link ConditionIdentity} are listed
 * as two, and which one is in force is core policy (design D10).
 *
 * <p>{@code calledHuman} is the tracker's needs-human state on the condition task, the state
 * {@code callHumanOnCondition} sets and a human may set by hand; it is a fact of the task, not a
 * component of its record, so a record rewritten by {@code recordCondition} neither sets nor clears
 * it.
 *
 * <p>Inert value data compared by content.
 *
 * <p>Implements FR11, FR16 of add-subscription-limit-gate.
 *
 * @param ref the condition task's canonical identity; never null
 * @param reading the record as written, or the fact that it could not be read; never null
 * @param calledHuman true when the condition task is in the tracker's needs-human state
 */
public record ConditionTask(ConditionRef ref, ConditionReading reading, boolean calledHuman) {}
