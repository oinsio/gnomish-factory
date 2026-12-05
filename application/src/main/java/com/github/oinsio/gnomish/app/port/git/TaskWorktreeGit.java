package com.github.oinsio.gnomish.app.port.git;

import com.github.oinsio.gnomish.app.project.RegisteredClone;
import com.github.oinsio.gnomish.app.serve.TaskEnvironmentDisposal;
import com.github.oinsio.gnomish.domain.engine.TaskOutcome;
import java.nio.file.Path;
import java.util.Optional;

/**
 * The worktree-level git capabilities a use case needs: materialize a task's worktree, reconcile it
 * against what the remote holds, salvage uncommitted leftovers, and clean up when a task reaches a
 * terminal outcome.
 *
 * <p>An {@code application}-owned port (FR12b, design D12 of split-into-modules) — see {@link
 * TaskBranchGit} for why these capabilities are expressed as ports rather than constructed
 * in-place. "Worktree" here means the isolated working copy a task is executed in, whatever the
 * backend calls it.
 *
 * <p>Implements FR9, FR10, FR15, NFR-R3 of add-git-workflow; FR12b of split-into-modules; FR9,
 * NFR-R2 of add-project-registry; FR8 of fix-terminal-receipt-convergence; FR19 of
 * migrate-verify-to-executor-contract; FR22 of harden-verification-integrity.
 */
public interface TaskWorktreeGit {

    /**
     * Ensures the worktree of {@code branch} exists, creating it if absent over the existing local
     * branch — the branch is the {@link LocalTaskBranch} {@link TaskBranchGit#ensureLocalTaskBranch}
     * or {@link TaskBranchGit#adopt} answered, so a clone that holds the branch only as a
     * remote-tracking ref cannot reach this entry, and git is never left to resolve a name into a
     * branch of its own making (design D10, D11 of fix-terminal-receipt-convergence). A local
     * branch that is absent after all fails the call; it is never created here.
     *
     * @param clone the registered clone the worktree is linked to; the worktree is materialized in
     *     its own worktree folder (FR9, NFR-R2 of add-project-registry); never null
     * @param branch the task's local branch, as the adoption owner answered it; never null
     * @return the worktree's path; never null
     */
    Path ensureWorktree(RegisteredClone clone, LocalTaskBranch branch);

    /**
     * The task's worktree, when the clone already has one registered — never creating it: a reader
     * that must reconcile the way a host resume does, through the worktree, when one exists, and
     * through the clone's refs otherwise (the operator's admission, design D27 of
     * harden-verification-integrity).
     *
     * @param clone the registered clone the worktree would be linked to; never null
     * @param taskId the tracker's original taskId; never null
     * @return the worktree's path, or empty when the clone registers none for the task
     */
    Optional<Path> existingWorktree(RegisteredClone clone, String taskId);

    /**
     * Reconciles a task's local branch against its remote-tracking counterpart.
     *
     * @param worktreeRoot the worktree to reconcile; never null
     * @param taskId the tracker's original taskId; never null
     * @param branchName the task branch name; never null
     * @return how local and remote relate; never null
     * @throws DivergedBranchException if the two tips share no ancestry relationship and no claim
     *     is held on the task — the discard that resolves divergence is the claim protocol's
     *     arbitration, so a claimless caller is handed the decision (FR8 of
     *     harden-task-branch-contract)
     */
    DivergenceOutcome reconcile(Path worktreeRoot, String taskId, String branchName);

    /**
     * The salvage handle for {@code worktreeRoot}: commits uncommitted leftovers so a resumed
     * visit starts from a clean tree.
     *
     * @param worktreeRoot the worktree to salvage; never null
     * @return the salvage handle; never null
     */
    WorktreeSalvager salvage(Path worktreeRoot);

    /**
     * The interrupted verification the task's register names, read through the one recogniser of
     * both media (design D22 of migrate-verify-to-executor-contract): a registered snapshot, or a
     * registered pending commit above one. The register is the clone's, shared by its worktrees.
     *
     * @param worktreeRoot the task's worktree; never null
     * @param taskId the tracker's original taskId; never blank
     * @return the interrupted verification, or empty when the register names none
     */
    Optional<PendingVerification> interruptedVerification(Path worktreeRoot, String taskId);

    /**
     * Disposes of a task's worktree as {@code outcome} requires.
     *
     * @param cloneDir the clone the worktree is linked to; never null
     * @param worktreePath the worktree to clean up; never null
     * @param outcome the terminal outcome that ended the run; never null
     */
    void cleanUp(Path cloneDir, Path worktreePath, TaskOutcome outcome);

    /**
     * The dispose-shaped seam the {@code serve} worktree janitor hands an eligible environment's
     * key to (FR14, design D10 of add-factory-serve): one bound disposer for the given clone's own
     * worktree folder, keyed by the sanitized directory name the janitor found while scanning.
     *
     * @param clone the registered clone that owns the worktree registrations and whose worktree
     *     folder the per-task worktrees live in; never null
     * @return the disposer; never null
     */
    TaskEnvironmentDisposal environmentDisposal(RegisteredClone clone);

    /**
     * Prunes worktree registrations whose directories no longer exist.
     *
     * @param cloneDir the clone to prune; never null
     */
    void pruneWorktrees(Path cloneDir);
}
