package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException;
import java.nio.file.Path;

/**
 * The base a host-mode closing write builds on: the file or tree entry at the task's
 * <b>registered commit</b>, read by the writer that is about to commit over it (design D18 of
 * tighten-spec-contract). Not a reader of task-branch state — no pickup decision is made from what
 * it returns. A lifecycle write reads {@code task.json} here to rewrite it ({@link RequiredTaskJson},
 * {@link RequiredTaskState}), and the restore asks here whether there is a state directory to put
 * back ({@link EnvelopeRestore}). {@link GitShowTip} runs the same two commands for the readers. The cleanup commit is not among them: it is written over bare objects at the
 * branch tip ({@link GitObjectsTerminalCommits#cleanUp}, design D8 of
 * fix-terminal-receipt-convergence).
 *
 * <p>The register, not the worktree's {@code HEAD}: in host mode the gnome commits on the branch
 * between closing commits, so {@code HEAD} may carry an envelope it shaped, and a closing commit
 * built on that would launder it into the factory's record. The writers restore the factory-owned
 * paths from the same commit before they stage ({@link EnvelopeRestore}), so what a closing commit
 * carries of the factory's is the register's, whatever the gnome committed above it. Every pickup
 * decision reads at the registered commit too ({@link GitShowTip}, design D13).
 *
 * <p>The caller passes the commit, never the register's name: a name is resolved again by every
 * command, so two reads by it can come from two registered commits (design D7 of
 * fix-torn-pair-read).
 *
 * <p>The answers pass the same gate as every revision-scoped read: an invocation cut off before its
 * own exit throws {@link BranchTipUnavailableException} rather than answering "absent" (NFR-R2 of
 * fix-envelope-medium).
 *
 * <p>Implements FR2, FR4, NFR-R2 of fix-envelope-medium; FR13, NFR-S2 of tighten-spec-contract;
 * FR8 of fix-torn-pair-read.
 */
final class RegisterBase {

    private RegisterBase() {}

    /**
     * The read at the registered commit, with git's own refusal kept: a revision with no such path
     * and a corrupt object both exit non-zero and say which in {@code stderr}.
     *
     * @param runner the git subprocess seam
     * @param worktree the task worktree; the object store is the clone's
     * @param registered the commit the caller's reading of the pair named
     * @param path the repository-relative path to read
     * @return the invocation's own result, exit code and captured streams included
     */
    static GitCommandResult show(GitRunner runner, Path worktree, RegisteredCommit registered, String path) {
        String commit = registered.id();
        return GitReadGate.answered(commit, "show", runner.run(worktree, "show", commit + ":" + path));
    }

    /**
     * Whether the registered commit's tree carries an entry at {@code path}, asked by {@code git
     * ls-tree}: it prints a line for an entry, nothing for a path the tree does not carry, and exits
     * non-zero when the commit or its tree cannot be read. {@code git cat-file -e} exits 128 for the
     * last two alike, so it cannot tell "no such path" from "could not look" (design D7 of
     * fix-torn-pair-read).
     *
     * @param runner the git subprocess seam
     * @param worktree the root of the task worktree, which {@code path} is relative to
     * @param registered the commit the caller's reading of the pair named
     * @param path the repository-relative path to test, e.g. {@code .gnomish-task}; git takes it
     *     literally, wildcards included, unless it begins with a colon
     * @return {@code true} when the registered commit's tree carries an entry at that path
     * @throws BranchTipUnavailableException if git did not answer: the invocation was cut off, or the
     *     clone does not hold the commit or its tree
     */
    static boolean carries(GitRunner runner, Path worktree, RegisteredCommit registered, String path) {
        String commit = registered.id();
        GitCommandResult listed =
                GitReadGate.answered(commit, "ls-tree", runner.run(worktree, "ls-tree", commit, "--", path));
        if (listed.exitCode() != 0) {
            throw new BranchTipUnavailableException(
                    commit, "ls-tree", listed.exitCode(), listed.stderr().forLog());
        }
        return !listed.stdout().isBlank();
    }
}
