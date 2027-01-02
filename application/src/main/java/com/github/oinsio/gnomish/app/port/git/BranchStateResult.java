package com.github.oinsio.gnomish.app.port.git;

import com.github.oinsio.gnomish.domain.branch.BranchShape;
import com.github.oinsio.gnomish.domain.engine.RunState;
import com.github.oinsio.gnomish.domain.engine.TaskState;

/**
 * The outcome of the git adapter's branch-state reader: either the task branch was located and its
 * {@code .gnomish-task/} documents read, or no branch exists anywhere
 * for the requested task. Modeled as a sealed interface rather than a thrown exception because
 * "task not found" is a legitimate, caller-decidable outcome — a merged-and-deleted branch, a
 * typo'd task id — not a defect, matching the {@link BranchLocation} precedent this reader is built
 * on.
 *
 * <p>A branch whose tip carries no readable {@code .gnomish-task/} envelopes — delivered, bare, or
 * one of the four quarantine shapes — is neither of those two: it is a {@link Shaped} answer
 * naming what the classifier saw, so inspection reports every legal shape calmly instead of failing
 * on the files a shape does not have (FR16 of harden-task-branch-contract).
 *
 * <p>Implements FR13 of add-git-workflow; FR16 of harden-task-branch-contract; FR23 of
 * harden-verification-integrity; FR16 of add-signal-transitions.
 */
public sealed interface BranchStateResult {

    /**
     * The task branch was found and its two documents read, both from the one registered commit
     * (design D13 of tighten-spec-contract). The reader hands over what the branch records and builds
     * no report, because a report also needs the task's law, which the branch does not hold; the
     * record's pin and base commit say where that law is (design D21 of add-signal-transitions).
     *
     * @param record what {@code task.json} records, the task's pinned base among it; never null
     * @param state what {@code state.json} of the same commit records; never null
     * @param shape the classifier's verdict for this branch, whose diagnosis the caller shows
     *     beside the report where the name is not the whole answer — a {@link
     *     BranchShape.ForeignRange} (FR23 of harden-verification-integrity); never null
     */
    record Found(TaskRecord record, TaskState state, BranchShape shape) implements BranchStateResult {}

    /**
     * The task branch was found and classified, but its tip carries no report to render — {@link
     * BranchShape#tipCarriesState()} is false, or the tip is a pre-contract {@link
     * BranchShape.Run} in {@link RunState.Created} holding {@code task.json} without {@code
     * state.json} (FR3). The
     * caller renders the shape; the four quarantine shapes are the ones that refuse inspection.
     *
     * @param shape the classifier's verdict for this branch; never null
     */
    record Shaped(BranchShape shape) implements BranchStateResult {}

    /**
     * No {@code gnomish/<task>} branch exists locally, as a remote-tracking ref, or on {@code
     * origin} — including after the narrow fetch attempt (see {@link BranchLocation.NotFound}).
     */
    record NotFound() implements BranchStateResult {}
}
