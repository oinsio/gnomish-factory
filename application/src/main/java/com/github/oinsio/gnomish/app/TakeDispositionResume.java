package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.branch.BranchQuarantineException;
import com.github.oinsio.gnomish.app.branch.BranchRecoveryFailedException;
import com.github.oinsio.gnomish.app.port.git.BoundaryViolationException;
import com.github.oinsio.gnomish.app.port.git.TaskGit;
import com.github.oinsio.gnomish.app.take.TakeResult;
import com.github.oinsio.gnomish.app.take.TerminalWriteRetry;
import com.github.oinsio.gnomish.domain.branch.BranchShape;
import com.github.oinsio.gnomish.domain.engine.port.RunEndingRefusal;

/**
 * The "branch already exists" half of {@link TakeDisposition}'s {@code Ready} case (FR9, D3): the
 * ONE routing table a just-claimed existing branch is dispatched through, in host and container
 * mode alike (design D8 of add-serve-sandbox-lifecycle).
 *
 * <p>The table's input is the branch's classified {@linkplain
 * com.github.oinsio.gnomish.domain.branch.BranchShape shape} — never the tracker (which post-claim
 * always reports {@code Working} held by us), and never a predicate this file derives for itself
 * (FR2 of harden-task-branch-contract). Because the shape set is sealed, the switch below has no
 * default: adding a shape fails the build here until this route names it, which is the property
 * that keeps "every shape has exactly one recovery owner" true as the contract grows. The routes
 * that need a loaded branch continue in {@link TakeLoadedBranchRoutes}.
 *
 * <p>Everything mode-specific — worktree versus box, where {@code state.json} is read, whether a
 * "tracker-write pending" marker can be cleared at all — is reached through {@link ResumeMechanics}.
 *
 * <p>Implements FR9, D3 of add-tracker-port; FR10, D10, NFR-C1 of add-claim-heartbeat; FR1 of
 * add-serve-sandbox-lifecycle; FR2, FR15 of harden-task-branch-contract; FR11 of
 * make-checkpoint-gate-durable (a gate loads the branch like any resumable shape; the loaded
 * routes decide approve-and-continue versus re-delivering a lost park); FR10 of
 * fix-terminal-receipt-convergence; FR23 of harden-verification-integrity; FR4 of add-subscription-limit-gate.
 *
 * @param <B> the loaded-branch bundle {@code mechanics} produces
 * @param retry the bounded terminal-write retry every reconciled tracker write runs under — the
 *     slot wiring's (FR18 of supervise-daemon-loops-and-embed-dashboard)
 */
record TakeDispositionResume<B extends ResumedBranch>(
        ResumeMechanics<B> mechanics, TakeDecisionResume<B> decisionResume, TaskGit git, TerminalWriteRetry retry) {

    /**
     * Dispatches the order's task branch on its classified shape (see class javadoc).
     *
     * <p>Implements FR9, D3 of add-tracker-port; FR1 of add-serve-sandbox-lifecycle; FR2, FR15 of
     * harden-task-branch-contract.
     *
     * @param order the take order of the just-claimed task; never null
     * @param shape the branch tip's classification, as the caller read it once
     */
    TakeResult resumeExisting(TakeOrder order, BranchShape shape) {
        if (shape.isClean()) {
            return routeByShape(order, shape);
        }
        // A non-clean shape is being repaired, and this is the one place that knows it: a failure
        // below is a failed recovery, so it is named as one before it reaches the take's crash
        // boundary, where the two categories of the unified accounting are otherwise
        // indistinguishable (FR14). Deliberate control flow keeps its own meaning — a usage refusal
        // still exits 2, and the two branch verdicts already carry their own classification. So does a
        // boundary violation of the resume's lifecycle commit or salvage: the next pickup reads the
        // same range, so it parks rather than counts (design D28 rule 4 of
        // harden-verification-integrity); and so does a run-ending refusal — the runtime-disk
        // refusal among them — the run's wherever it is met (D17 as amended; D3 of add-subscription-limit-gate).
        try {
            return routeByShape(order, shape);
        } catch (UsageException
                | BranchQuarantineException
                | BoundaryViolationException
                | RunEndingRefusal
                | BranchRecoveryFailedException classified) {
            throw classified;
        } catch (RuntimeException failure) {
            throw new BranchRecoveryFailedException(order.taskId(), shape, failure);
        }
    }

    private TakeResult routeByShape(TakeOrder order, BranchShape shape) {
        String taskId = order.taskId();
        return switch (shape) {
            // Delivery is terminal: the branch is done and only the tracker write may be owed.
            case BranchShape.Delivered() -> new TakeReconcileFinish(git).deliverCompleted(order, retry);
            case BranchShape.Created(),
                    BranchShape.InProgress(),
                    BranchShape.AwaitingApproval(),
                    BranchShape.Answered(),
                    BranchShape.Parked(),
                    BranchShape.CompletedUncleaned() -> routes().route(order);
            // The first read decides nothing for a foreign range (design D28 rule 2 of
            // harden-verification-integrity): it is taken before the reconcile with origin, so a
            // push not yet fetched is missing and a range removed at origin is still here. The
            // resume bootstrap's gate classifies again after its reconcile and parks the task.
            case BranchShape.ForeignRange ignoredForeign -> routes().route(order);
            // Bare is routed to the fresh-claim path before resume is ever reached (TakeWorkRouter),
            // so arriving here with it is a routing defect, not a branch state — and the four
            // non-recoverable shapes stop the run with their own diagnosis (FR15). Unregistered is
            // one of them here: the locate's touchpoint fetch already ran (none for a local head,
            // NG5 of fix-terminal-receipt-convergence), so no register is left to roll forward from.
            case BranchShape.Bare() -> throw new BranchQuarantineException(taskId, shape);
            case BranchShape.Unregistered ignoredUnregistered -> throw new BranchQuarantineException(taskId, shape);
            case BranchShape.UnsupportedVersion ignoredVersion -> throw new BranchQuarantineException(taskId, shape);
            case BranchShape.Corrupt ignoredCorrupt -> throw new BranchQuarantineException(taskId, shape);
            case BranchShape.Unknown ignoredUnknown -> throw new BranchQuarantineException(taskId, shape);
        };
    }

    private TakeLoadedBranchRoutes<B> routes() {
        return new TakeLoadedBranchRoutes<>(mechanics, decisionResume, git, retry);
    }
}
