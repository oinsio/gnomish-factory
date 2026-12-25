package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.branch.BranchQuarantineException;
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer;
import com.github.oinsio.gnomish.app.port.git.DeliveredBranchState;
import com.github.oinsio.gnomish.app.port.git.DeliveredRecord;
import com.github.oinsio.gnomish.app.port.git.RecordedRoundsRead;
import com.github.oinsio.gnomish.app.port.git.TaskBranchGit;
import com.github.oinsio.gnomish.app.port.git.TaskGit;
import com.github.oinsio.gnomish.app.take.FinishTransition;
import com.github.oinsio.gnomish.app.take.TakeResult;
import com.github.oinsio.gnomish.app.take.TerminalWriteRetry;
import com.github.oinsio.gnomish.domain.branch.BranchShape;
import com.github.oinsio.gnomish.domain.engine.TaskOutcome;
import com.github.oinsio.gnomish.domain.engine.TaskState;

/**
 * The completion half of reconcile-on-resume (FR9, FR10 of harden-task-branch-contract): a branch
 * that recorded {@code Completed} while its tracker finish never landed is finished — never
 * re-executed — in the two shapes such a branch can be found in.
 *
 * <ul>
 *   <li>{@code Delivered} — the cleanup commit stripped the envelope, so the delivered state is
 *       recovered from branch history through the {@link TaskBranchGit} port ({@link
 *       #deliverCompleted});
 *   <li>{@code CompletedUncleaned} — the envelope is still at the tip, frozen by a kill between the
 *       outcome commit and the tracker write, so the finish is completed and the cleanup commit
 *       follows it ({@link #finishUncleaned}).
 * </ul>
 *
 * <p>Both go through the same {@link TakeFinishReport#finish} a fresh completion uses — identical
 * report text, identical {@link TakeResult.Delivered}, identical {@link
 * com.github.oinsio.gnomish.app.take.ClaimGuard} pre-write guard — and both are recovered
 * transitions, so the tracker is probed before the write is re-driven and a finish that already
 * landed is never posted twice. Zero engine rounds either way: a {@code Completed} task has no
 * legitimate resume, and re-running its last stage would pay for delivered work (NFR-C1).
 *
 * <p>Both read the rounds their report lists through the same {@link TakeFinishReport}, built over
 * the task-git bundle this reconcile holds, from the branch's history up to its register: the same
 * rows a fresh finish read before its outcome commit (FR24 of harden-verification-integrity).
 *
 * <p>The park half lives in {@link TakeReconcile}; this class was split from it for file size.
 *
 * <p>Implements FR9, FR10 of harden-task-branch-contract; FR10, D10, NFR-C1 of add-claim-heartbeat;
 * FR24 of harden-verification-integrity; NFR-R2, UX2 of model-task-run-aggregate.
 */
final class TakeReconcileFinish {

    private final TaskGit git;
    private final TakeFinishReport finishReport;

    /**
     * @param git the task-git capability set the delivered branch state and the recorded rounds
     *     are read through; never null
     */
    TakeReconcileFinish(TaskGit git) {
        this.git = git;
        this.finishReport = new TakeFinishReport(new RecordedRoundsRead(git.store()));
    }

    /**
     * Posts the deferred finish for a delivered-but-unfinished branch and returns {@link
     * TakeResult.Delivered}, running no engine round (FR10, D10, NFR-C1).
     *
     * <p>Implements FR10, D10, NFR-C1 of add-claim-heartbeat.
     *
     * @param order the take order of the just-claimed task whose branch recorded {@code Completed}:
     *     the clone, the task's identity, the tracker the deferred finish is made through, and this
     *     instance's identity for the pre-write claim check; never null
     * @param retry the bounded terminal-write retry the deferred finish runs under, the slot
     *     wiring's (FR18 of supervise-daemon-loops-and-embed-dashboard); never null
     * @return the {@link TakeResult.Delivered} the deferred finish produced; never null
     * @throws BranchQuarantineException when a file of the completed commit cannot be read, in its
     *     delivered form, which the take's quarantine park answers (UX2 of model-task-run-aggregate)
     */
    TakeResult deliverCompleted(TakeOrder order, TerminalWriteRetry retry) {
        DeliveredBranchState delivered =
                switch (git.branches().readDelivered(order.run().cloneDir(), order.taskId())) {
                    case DeliveredRecord.Read(DeliveredBranchState read) -> read;
                    // The finish is built from this record, and the next read of it is the same, so
                    // the task parks once, with no abort counted (design D3 as amended 2026-12-20 of
                    // model-task-run-aggregate).
                    case DeliveredRecord.Unreadable(BranchShape shape) ->
                        throw BranchQuarantineException.ofDeliveredRecord(order.taskId(), shape);
                };
        var completed = new TaskOutcome.Completed(delivered.finalState(), delivered.context());
        // A recovered completion, so the tracker is probed before the write is re-driven (FR10): a
        // task already finished there needs no second finish, only the cleanup this tip already has.
        return finishReport.finish(
                completed,
                TaskIdSanitizer.branchName(order.taskId()),
                order,
                retry,
                new FinishTransition.Recovered(() -> {}));
    }

    /**
     * Finishes a tip that records {@code Completed} while its envelope is still there — the {@code
     * CompletedUncleaned} shape, frozen by a kill between the outcome commit and the tracker finish
     * (FR9, FR10). The tracker is probed first, the finish re-driven only when it is genuinely
     * absent, and the cleanup commit — the destructive last step — follows the confirmed write. The
     * engine is never re-entered: every stage of this task passed, and re-running the last one would
     * pay for work already delivered (NFR-C1).
     *
     * <p>Implements FR9, FR10 of harden-task-branch-contract.
     *
     * @param branch the resumed branch recording the completed outcome
     * @param finalState the branch's last durably recorded state, read by the caller's mechanics
     * @param cleanup the destructive tail: the cleanup commit and the workspace disposal behind it
     * @param order the take order of the just-claimed task: the tracker the deferred finish is
     *     made through, the task's identity, and this instance's identity for the pre-write claim
     *     check; never null
     * @param retry the bounded terminal-write retry the deferred finish runs under; never null
     * @return the {@link TakeResult.Delivered} the deferred finish produced; never null
     */
    TakeResult finishUncleaned(
            ResumedBranch branch, TaskState finalState, Runnable cleanup, TakeOrder order, TerminalWriteRetry retry) {
        var completed = new TaskOutcome.Completed(finalState, branch.context());
        return finishReport.finish(
                completed, branch.branchName(), order, retry, new FinishTransition.Recovered(cleanup));
    }
}
