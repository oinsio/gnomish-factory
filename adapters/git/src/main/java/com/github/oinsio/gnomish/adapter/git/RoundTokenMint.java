package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.port.git.CurrentRound;
import com.github.oinsio.gnomish.domain.engine.RoundToken;
import java.nio.file.Path;

/**
 * The one minting of a fresh round's {@link RoundToken} in a branch mode (FR21 of
 * define-executor-contract; design D7 of extract-agent-round-runner as amended): it reads the tip
 * the round opens on, refuses a tip it could not read, since a round never opens under nothing,
 * parses it through {@link RoundToken#of} and opens the round in the
 * run's {@link CurrentRound}. Its two callers differ only in where the tip lives: the host git-mode
 * decoration {@link MidRoundPushRounds} reads the task worktree's {@code HEAD} ({@link #openOnHead}),
 * the box source {@link SandboxRoundEnvironmentSource} the task branch in the factory clone ({@link
 * #openOnBranch}). Both are read through {@link RefLookup}. A resumed round never
 * comes here: it restores the token its record carries ({@link CurrentRound#restore}).
 *
 * <p>Replaces the declared pair the two callers kept by hand, each with its own copy of the steps
 * (preference 1 of the manual-sync-pairs rule: both ends share {@code adapters/git}).
 *
 * <p>Implements FR21 of define-executor-contract; M1 of extract-agent-round-runner; FR12 of
 * fix-torn-pair-read.
 */
final class RoundTokenMint {

    private final GitRunner runner;
    private final CurrentRound rounds;

    /**
     * @param runner the git subprocess runner the tip is resolved through; never null
     * @param rounds the run's round cell each minted token is opened in; never null
     */
    RoundTokenMint(GitRunner runner, CurrentRound rounds) {
        this.runner = runner;
        this.rounds = rounds;
    }

    /**
     * Opens a fresh round on the commit {@code worktree} has checked out.
     *
     * @param worktree the task worktree
     * @return the opened round's token, read back from the cell
     * @throws com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException if no commit is
     *     checked out or {@code HEAD} cannot be read; no round is opened then
     */
    RoundToken openOnHead(Path worktree) {
        rounds.open(RoundToken.of(VerifiedTip.checkedOut(new RefLookup(runner).head(worktree))));
        return rounds.opened();
    }

    /**
     * Opens a fresh round on the tip of the task branch in {@code clone}.
     *
     * @param clone the factory clone the branch lives in
     * @param taskId the tracker's original taskId, whose task branch head is read
     * @return the opened round's token, read back from the cell
     * @throws com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException if the branch is
     *     missing or cannot be read; no round is opened then
     */
    RoundToken openOnBranch(Path clone, String taskId) {
        rounds.open(branchTip(runner, clone, taskId));
        return rounds.opened();
    }

    /**
     * The token a round opening now on the task branch would hold, read and parsed as {@link
     * #openOnBranch} reads it, opening nothing — the key of the first box, made live for the round
     * about to open (design D11 of harden-verification-integrity, {@link RoundBox#first}).
     *
     * @throws com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException if the
     *     branch is missing or cannot be read
     */
    static RoundToken branchTip(GitRunner runner, Path clone, String taskId) {
        String head = TaskBranchRefs.head(taskId);
        return RoundToken.of(VerifiedTip.existing(head, new RefLookup(runner).id(clone, head)));
    }
}
