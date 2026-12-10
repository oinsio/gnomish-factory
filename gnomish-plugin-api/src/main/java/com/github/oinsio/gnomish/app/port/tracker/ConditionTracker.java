package com.github.oinsio.gnomish.app.port.tracker;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The tracker port's condition-task surface (design D5, D9, D10 of add-subscription-limit-gate):
 * the operations that keep, list and end the record of a provider hold, and the one that marks a
 * claimed task as held by it. Every adapter offers it, as part of {@link Tracker}, which extends
 * it; a core reader that needs only conditions takes this interface.
 *
 * <p>The port returns raw condition tasks and folds, compares and judges nothing: which condition
 * tasks are one condition — those of one {@link ConditionIdentity}, a key and a model scope (design
 * D20) — and which condition is in force, is core policy with one owner. A condition task is never
 * a task: no task operation of {@link Tracker} reports, fetches or claims one (FR15).
 *
 * <p>No operation here takes a lock or decides a winner (design D10): two instances may each
 * create a condition task of one identity, an update is last-write-wins, and a close is idempotent; the
 * readers' fold makes the duplicates harmless.
 *
 * <p>Implements FR16 of add-subscription-limit-gate.
 */
public interface ConditionTracker {

    /**
     * Returns every open condition task with its record as written and its called-human fact, in
     * one read whatever the number of tasks in the tracker: no task is read (NFR-P1). Two condition
     * tasks of one key are two entries, unfolded; a record the adapter cannot parse is an entry with
     * {@link ConditionReading.Unreadable}, never an omission.
     * <p>Implements FR16, NFR-P1 of add-subscription-limit-gate.
     * @return the open condition tasks, possibly empty; never null
     */
    List<ConditionTask> listConditions();

    /**
     * Records a condition: creates a condition task carrying {@code record} and {@code text} when
     * {@code open} is null, or replaces the record and text of the condition task {@code open}
     * names. Never reopens a condition task that is closed, and never changes its called-human
     * fact.
     *
     * <p>A human may close the condition task between the caller's listing and this call (design
     * D16). When {@code open} names a condition task that is closed, or one the tracker does not
     * know, the call creates a new condition task carrying {@code record} and {@code text} and
     * returns the new task's reference: nothing is reopened, and the record is listed after every
     * successful call. The adapter decides this within the call, never by a read before the write;
     * a second open condition task this may leave beside another instance's is folded by the
     * readers (design D10).
     * <p>Implements FR5, FR16, NFR-R2 of add-subscription-limit-gate.
     * @param open the condition task to update, as the caller's latest listing reported it, or
     *     {@code null} to create one; a closed or unknown one is not updated, and a new condition
     *     task is created instead
     * @param record the record to write; never null
     * @param text the finished title and text a human reads on the condition task; never null
     * @return the reference of the condition task written: {@code open} when it was updated, a new
     *     reference when one was created; never null
     */
    ConditionRef recordCondition(@Nullable ConditionRef open, ConditionRecord record, ConditionText text);

    /**
     * Closes a condition task, after which no listing reports it. Closing one that is already
     * closed, by the factory or by a human, succeeds and changes nothing.
     * <p>Implements FR10, FR16 of add-subscription-limit-gate.
     * @param ref the condition task's canonical identity; never null
     */
    void closeCondition(ConditionRef ref);

    /**
     * Puts an open condition task into the tracker's needs-human state, which the next listing
     * reports as its called-human fact. Calling a human twice equals calling once; a closed
     * condition task is never reopened.
     * <p>Implements FR11, FR16 of add-subscription-limit-gate.
     * @param ref the condition task's canonical identity; never null
     */
    void callHumanOnCondition(ConditionRef ref);

    /**
     * Records on a claimed task, under the caller's claim, which condition holds it, with {@code
     * note} as the text a human reads. Changes no state: the task stays {@code Working} under the
     * same holder, and its abort facts are unchanged. A later {@code listReady} entry of the task
     * names {@code condition} as its held fact until a claim follows the marker. Idempotent per
     * claim tenure: marking the same task held again under the same claim leaves one marker on the
     * task, carrying the latest condition and note, never a second one beside the first.
     * <p>Implements FR9, FR16, NFR-O2, NFR-R1 of add-subscription-limit-gate.
     * @param ref the claimed task's canonical identity; never null
     * @param condition the identity of the condition that holds the task — its key and model scope
     *     (design D20), so a task held by one limit is told apart from one held by another limit of
     *     the same account; never null
     * @param note finished text naming what holds the task and until when; never blank
     */
    void markHeld(TaskRef ref, ConditionIdentity condition, String note);
}
