package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.file.Path;

/**
 * The host worktree's two branch facts and its tip read: where {@code HEAD} stands ({@link
 * HeadPosition}), does a commit read there still descend from a given tip, and which commit is checked
 * out. The round boundary ({@link HostRoundBoundary}) asks the first: a worktree off the task branch
 * is a violation, and a {@code HEAD} git could not read cannot be verified. The best-effort pushes
 * ({@link BestEffortPush}, {@link MidRoundPushListener}) ask both as their skip-with-WARN
 * precondition, through the same git invocations rather than copies of them. The committed range
 * itself is judged by {@link GnomeRangeInspection}.
 *
 * <p>The tip read here ({@link #readHead()}) refuses when it establishes no commit, and each caller
 * makes the refusal its own answer: the poll skips the observation (FR13 of
 * harden-logging-observability), the boundary cannot be verified. The word {@code HEAD} is given to
 * no command that would search other namespaces for it (design D11 of fix-torn-pair-read).
 *
 * <p>Implements FR12, NFR-S1 of add-git-workflow; FR13 of harden-logging-observability; FR13 of
 * tighten-spec-contract; FR12 of fix-torn-pair-read.
 */
final class HostBranchProbe {

    private final GitRunner runner;
    private final Path worktreeRoot;
    private final String branchRef;

    /**
     * @param runner the git subprocess runner
     * @param worktreeRoot the task worktree root; git commands run with this path as {@code cwd}
     * @param taskId the tracker's original taskId; names the task branch gnome commits must still be
     *     on ({@link TaskBranchRefs#head})
     */
    HostBranchProbe(GitRunner runner, Path worktreeRoot, String taskId) {
        this.runner = runner;
        this.worktreeRoot = worktreeRoot;
        this.branchRef = TaskBranchRefs.head(taskId);
    }

    /**
     * The commit the worktree has checked out, read by {@link RefLookup#head}.
     *
     * @throws BranchTipUnavailableException if no commit is checked out or git could not say; its
     *     message carries the reason
     */
    String readHead() {
        return VerifiedTip.checkedOut(new RefLookup(runner).head(worktreeRoot));
    }

    /**
     * Whether {@code HEAD} names the task branch, read by {@link RefLookup#headName}. The full ref names
     * are compared, because git shortens a name only as far as it stays unambiguous: beside a tag of the
     * branch's name it prints {@code heads/<name>} (design D11 of fix-torn-pair-read). A detached {@code
     * HEAD}, which that read confirmed, names no branch, so it is off the task branch. Never throws: a question git did not answer
     * is an answer of its own, which carries the reason.
     */
    HeadPosition headPosition() {
        try {
            return new RefLookup(runner)
                            .headName(worktreeRoot)
                            .filter(branchRef::equals)
                            .isPresent()
                    ? new HeadPosition.OnBranch()
                    : new HeadPosition.OffBranch();
        } catch (BranchTipUnavailableException unread) {
            return new HeadPosition.Unread(UntrustedText.factory(unread.reason()));
        }
    }

    /** True iff {@code previousTip} is an ancestor of {@code tip}; both are commit ids. */
    boolean isAncestor(String previousTip, String tip) {
        return runner.run(worktreeRoot, "merge-base", "--is-ancestor", previousTip, tip)
                        .exitCode()
                == 0;
    }
}
