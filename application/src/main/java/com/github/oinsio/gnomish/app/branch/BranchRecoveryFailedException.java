package com.github.oinsio.gnomish.app.branch;

import com.github.oinsio.gnomish.domain.branch.BranchShape;
import java.io.Serial;

/**
 * Carries whatever escaped the resume of a branch whose shape is not clean: the completion of a
 * park's pending tracker write, the finish of a `Completed`-without-cleanup tip, or the resume of a
 * parked task. It states one fact, "this was a repair", and says nothing about what the failure
 * means. The claimed run's failure dispatcher classifies the {@linkplain #failure() carried failure}
 * as it classifies an unwrapped one, so an outage, a refusal or a quarantine keeps its own outcome
 * (FR11, design D10 of fix-torn-pair-read).
 *
 * <p>Only a failure with no outcome of its own reaches the crash arm, and only that arm reads the
 * wrapper. Such a failure is an infrastructure abort and spends one attempt of the unified
 * accounting, in the recovery category rather than the crash one (FR14, design D9 of
 * harden-task-branch-contract), which is what lets a quarantine report say "this task cannot be
 * repaired" instead of "this task keeps dying".
 *
 * <p>The wrapper exists precisely because the two categories are otherwise indistinguishable at the
 * crash boundary: an exception escaping a repair and an exception escaping an ordinary round both
 * arrive at the same {@code catch} in the take's claim lifecycle. Wrapping at the routing table —
 * the one place that knows a non-clean shape was being repaired — keeps the classification where
 * the knowledge is, instead of threading the shape down into the crash handler.
 *
 * <p>Implements FR14 of harden-task-branch-contract; FR11 of fix-torn-pair-read.
 */
public final class BranchRecoveryFailedException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final transient BranchShape shape;

    private final RuntimeException failure;

    /**
     * @param taskId the task whose repair failed; never blank
     * @param shape the non-clean shape being repaired; never null
     * @param failure what the repair died of; never null
     */
    public BranchRecoveryFailedException(String taskId, BranchShape shape, RuntimeException failure) {
        super("recovering the " + shape.label() + " branch of " + taskId + " failed: " + failure, failure);
        this.shape = shape;
        this.failure = failure;
    }

    /**
     * What the repair died of: the {@linkplain #getCause() cause}, typed as it was thrown, for the
     * dispatcher that classifies it and rethrows it when its exit code is its own.
     *
     * @return the failure this wrapper carries; never null
     */
    public RuntimeException failure() {
        return failure;
    }

    /**
     * The shape whose recovery failed, for a report that names what could not be converged.
     *
     * @return the non-clean shape being repaired; never null
     */
    public BranchShape shape() {
        return shape;
    }
}
