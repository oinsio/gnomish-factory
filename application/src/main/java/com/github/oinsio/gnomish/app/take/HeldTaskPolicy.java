package com.github.oinsio.gnomish.app.take;

import com.github.oinsio.gnomish.app.condition.ProviderCondition;
import com.github.oinsio.gnomish.app.condition.ProviderConditionView;
import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity;
import com.github.oinsio.gnomish.app.port.tracker.ReadyTask;
import java.util.List;
import java.util.Optional;

/**
 * The held-task predicate (design D7, D20 of add-subscription-limit-gate; the single-owner row "The
 * skip of a held task"), written once: the claim filter ({@link FeedPolicy#selectClaimCandidates},
 * which {@code serve}'s feed and bare {@code take} both call) and the board's {@code
 * EligibilityPolicy} ask here, as they share {@link BackoffPolicy#isBackedOff}.
 *
 * <ul>
 *   <li>{@link #holdingCondition} — a ready task whose held fact ({@link ReadyTask#heldBy()}) names a
 *       condition that is open and in force for this factory ({@link ProviderConditionView#inForce(
 *       ConditionIdentity)}) is skipped. A held fact whose identity has no open condition in force here
 *       — closed, due, of another account, of an executor this factory's law does not declare, or a
 *       key and scope no condition has — holds nothing (NFR-S1: a held marker alone, forged or stale,
 *       never holds a task; the risk note of D17).
 *   <li>{@link #givenBack} — a task carrying a held fact was claimed, met a hold and was released, so
 *       wherever it is not skipped it is an ordinary returned task: ahead of fresh work and outside the
 *       WIP limit ("A held task is skipped by the daemons its condition holds"). The adapters' {@code
 *       returned} fact reads park and reaper markers only, and a release writes neither.
 * </ul>
 *
 * <p>Pure logic over one folded view: the caller reads the view once (a feed cycle, a bare take, a
 * board invocation) and never the condition port itself.
 *
 * <p>Implements FR9, NFR-S1 of add-subscription-limit-gate.
 */
public final class HeldTaskPolicy {

    private HeldTaskPolicy() {}

    /**
     * The condition that holds {@code task} for this factory, if any.
     *
     * @param task a ready task; never null
     * @param conditions the folded view this decision is made on; never null
     * @return the in-force condition the task's held fact names, or empty when the task is not held here
     */
    public static Optional<ProviderCondition> holdingCondition(ReadyTask task, ProviderConditionView conditions) {
        ConditionIdentity heldBy = task.heldBy();
        return heldBy == null ? Optional.empty() : conditions.inForce(heldBy);
    }

    /**
     * Whether {@code task} is skipped by this factory: its held fact names a condition in force here.
     *
     * @param task a ready task; never null
     * @param conditions the folded view this decision is made on; never null
     * @return true when the task must not be claimed now
     */
    public static boolean isHeld(ReadyTask task, ProviderConditionView conditions) {
        return holdingCondition(task, conditions).isPresent();
    }

    /**
     * The entries of {@code readyTasks} not held for this factory, in their original order.
     *
     * @param readyTasks ready tasks; never null
     * @param conditions the folded view this decision is made on; never null
     * @return the entries {@link #isHeld} rejects removed; never null
     */
    public static List<ReadyTask> filterUnheld(List<ReadyTask> readyTasks, ProviderConditionView conditions) {
        return readyTasks.stream().filter(task -> !isHeld(task, conditions)).toList();
    }

    /**
     * Whether {@code task} ranks as returned work: its history shows it was given back, or it carries
     * a held fact — it was claimed, met a hold and was released.
     *
     * @param task a ready task; never null
     * @return true when the task goes ahead of fresh work and outside the WIP limit
     */
    public static boolean givenBack(ReadyTask task) {
        return task.returned() || task.heldBy() != null;
    }
}
