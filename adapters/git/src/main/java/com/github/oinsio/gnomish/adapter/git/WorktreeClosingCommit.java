package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.adapter.git.FactoryRegisterRead.RegisterReading;
import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException;
import com.github.oinsio.gnomish.untrustedtext.UntrustedParser;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.file.Path;
import java.util.function.Function;

/**
 * A host-mode closing commit — a round, a lifecycle transition, a salvage, the cleanup — made from
 * a task worktree's index and landed with its register in one ref transaction (design D13 of
 * tighten-spec-contract, amended 2026-10-13). Where {@code git commit} moved the branch first and
 * left the register to a second step, this writes the commit as an object ({@code write-tree},
 * {@code commit-tree}) and hands it to {@link FactoryRegister#close}, which moves the branch and the
 * register together: a kill anywhere before the transaction leaves an unreferenced object and both
 * refs where they were; after it, both name the commit.
 *
 * <p>The commit's parent is the task branch's tip, read with its register as one pair ({@link
 * FactoryRegisterRead#at}) under the compare-and-swap the transaction then holds both to; the caller
 * hands in the judgement of the range above the register for that reading — every host caller
 * {@link JudgedRange#hostUndefended}, since host mode judges no range at the register's move (design
 * D26 of harden-verification-integrity; {@code HostUndefendedRangeBoundarySpec}). The worktree stays consistent behind the transaction without a checkout: its
 * {@code HEAD} is the symbolic ref of the branch, so it follows; the index is the tree just
 * committed, and the working tree holds what was staged. A host gnome that switched its worktree to
 * another branch leaves {@code HEAD} there, as the evidence of what it did, and the closing commit
 * — an {@code Aborted} outcome, typically — still lands on the task branch, where every reader
 * looks. The steps run no hook and read the committer identity from the git configuration, exactly
 * as {@code git commit} does; an index whose tree equals the parent's is refused as "nothing to
 * commit", as {@code git commit} refuses it.
 *
 * <p>Implements FR13, NFR-S2 of tighten-spec-contract.
 */
@UntrustedParser
final class WorktreeClosingCommit {

    /** What one closing commit came to: the commit that landed, or the step that failed. */
    sealed interface Outcome {

        /** Both refs name {@code commit}. */
        record Landed(String commit) implements Outcome {}

        /** {@code step} failed; neither ref moved. */
        record Failed(String step, UntrustedText evidence) implements Outcome {}
    }

    private final GitRunner runner;
    private final FactoryRegister register;
    private final FactoryRegisterRead pair;

    WorktreeClosingCommit(GitRunner runner) {
        this.runner = runner;
        this.register = new FactoryRegister(runner);
        this.pair = new FactoryRegisterRead(runner);
    }

    /**
     * Commits {@code worktree}'s index with {@code message} on the task branch and lands the commit
     * with its register.
     *
     * @param worktree the task worktree, its index already staged
     * @param taskId the tracker's original taskId; names the branch and the register
     * @param message the commit message, the claim-epoch trailer already stamped
     * @param judge the judgement the caller owes the range above the register, for the pair as read
     *     here — on the host {@link JudgedRange#hostUndefended} (design D26 of
     *     harden-verification-integrity)
     * @return the commit that landed, or the step that failed
     */
    Outcome commit(Path worktree, String taskId, String message, Function<RegisterReading, JudgedRange> judge) {
        return close(worktree, taskId, message, false, judge);
    }

    /**
     * As {@link #commit}, but an index whose tree equals the parent's is committed too, as the box's
     * {@code --allow-empty} snapshot is: the host round snapshot, its one caller, gives every
     * completed round a snapshot commit, one that changed nothing included (design D22 of
     * migrate-verify-to-executor-contract).
     */
    Outcome commitAllowingEmpty(
            Path worktree, String taskId, String message, Function<RegisterReading, JudgedRange> judge) {
        return close(worktree, taskId, message, true, judge);
    }

    private Outcome close(
            Path worktree,
            String taskId,
            String message,
            boolean allowEmpty,
            Function<RegisterReading, JudgedRange> judge) {
        String branchRef = TaskBranchRefs.head(taskId);
        RegisterReading reading;
        try {
            reading = pair.at(worktree, taskId, branchRef);
        } catch (BranchTipUnavailableException unread) {
            return new Outcome.Failed(
                    "git rev-parse " + branchRef,
                    UntrustedText.factory("task branch read: " + String.valueOf(unread.getMessage())));
        }
        String parent = reading.tip();
        GitCommandResult base = runner.run(worktree, "rev-parse", parent + "^{tree}");
        if (!base.succeeded()) {
            return new Outcome.Failed("git rev-parse " + branchRef, base.failureDetail("task branch read"));
        }
        // @UntrustedParser warrant (design D11): an object id git printed for the factory's own
        //     revision, refused unless it is one full object id (FR17 of
        //     fix-terminal-receipt-convergence), used as an equality subject.
        String parentTree = base.stdout().forParsing().strip();
        if (!VerifiedTip.isObjectId(parentTree)) {
            return malformed("git rev-parse " + branchRef);
        }
        GitCommandResult tree = runner.run(worktree, "write-tree");
        if (!tree.succeeded()) {
            return new Outcome.Failed("git write-tree", tree.failureDetail("index write"));
        }
        String treeId = tree.stdout().forParsing().strip();
        if (!VerifiedTip.isObjectId(treeId)) {
            return malformed("git write-tree");
        }
        if (!allowEmpty && treeId.equals(parentTree)) {
            return new Outcome.Failed("git commit", UntrustedText.factory("nothing to commit in " + worktree));
        }
        GitCommandResult commit = runner.run(worktree, "commit-tree", treeId, "-p", parent, "-m", message);
        if (!commit.succeeded()) {
            return new Outcome.Failed("git commit-tree", commit.failureDetail("commit write"));
        }
        String commitId = commit.stdout().forParsing().strip();
        if (!VerifiedTip.isObjectId(commitId)) {
            return malformed("git commit-tree");
        }
        GitCommandResult landed;
        try {
            landed = register.close(worktree, taskId, commitId, reading, judge.apply(reading));
        } catch (IllegalStateException refused) {
            return new Outcome.Failed(
                    "closing ref transaction", UntrustedText.factory(String.valueOf(refused.getMessage())));
        }
        if (!landed.succeeded()) {
            return new Outcome.Failed("closing ref transaction", landed.failureDetail("ref transaction"));
        }
        return new Outcome.Landed(commitId);
    }

    /**
     * A step that exited zero without printing the full object ids it owes: a named failure that
     * lands nothing, never a parent, a tree or a commit built from a prefix.
     */
    private static Outcome malformed(String step) {
        return new Outcome.Failed(
                step, UntrustedText.factory(step + " exited 0 without printing a full object id; nothing landed"));
    }
}
