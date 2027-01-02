package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.adapter.git.FactoryRegisterRead.RegisterReading;
import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException;
import com.github.oinsio.gnomish.app.port.git.GitSalvageFailedException;
import com.github.oinsio.gnomish.app.port.git.WorktreeSalvager;
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import java.nio.file.Path;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reconciles uncommitted leftovers found in a resumed task worktree after divergence
 * reconciliation (task 4.8) has already run — the "process died mid-round" case (FR8, FR10,
 * design D10): the worktree's {@code HEAD} is exactly the last round (or service) commit {@link
 * com.github.oinsio.gnomish.domain.engine.port.AttemptPersistence#persist} left behind (see {@link
 * GitAttemptPersistence}, which commits atomically per round), so anything still dirty on top of
 * that {@code HEAD} is precisely the interrupted round's unsalvaged work.
 *
 * <p>Default (salvage, {@link #salvage}): the leftovers are committed as-is with {@link
 * ServiceCommitMessages#salvage()} — staged by {@link RoundStaging}, then a closing commit landed with its
 * register in one ref transaction ({@link WorktreeClosingCommit}), deliberately never routed
 * through {@link GitAttemptPersistence#persist}, since a salvage commit is not a round and must not
 * be counted in {@code state.json}'s attempts (FR10).
 * The next round's gnome sees the half-done work and the QC loop judges the result.
 *
 * <p>{@code --discard-work} ({@link #discard}): resets the worktree to {@code HEAD} — the last
 * recorded round's commit — discarding the leftovers entirely (tracked and untracked alike), so
 * the engine loop replays the interrupted round from a clean base. Never restarts the whole task:
 * only the one round in flight when the process died is replayed. A worktree with no commit checked
 * out, or whose {@code HEAD} git could not read, is left as it is, because git would then take the word
 * {@code HEAD} for a tag of that name and write its commit over the leftovers (design D11 of
 * fix-torn-pair-read).
 *
 * <p>Either way, the factory's own {@code .gnomish-task/} files come from the registered commit
 * and never from the dirty worktree or a {@code HEAD} the gnome committed above the register, per
 * the shared ownership policy in {@link FactoryOwnedPaths} (FR5, design D11 of
 * harden-task-branch-contract; design D18 of tighten-spec-contract) — restored by {@link
 * EnvelopeRestore}, the owner every host closing write uses. The salvage reads the pair once, first
 * ({@link WriteReading}), and both the restore and the salvage commit stand on that reading.
 *
 * <p>Kept in sync with {@link EnvironmentSalvage}: both must produce a salvage commit carrying the
 * claim-epoch trailer, restore the factory-owned paths before staging — here from the registered
 * commit; there from the {@code HEAD} of the kept box's working copy, with the import refusing a box
 * range that changed an owned path and a merge that would — and, past the guard that tolerates a
 * base with no state directory, FAIL the salvage when that restore fails, rather than letting the
 * working copy's factory files ride into the commit. Both take the staging and the question about leftovers
 * from {@link RoundStaging}, here as calls and there as its script, so an ignore rule hides nothing under
 * the state directory from either. The discard is this end's alone: the container
 * end disposes its boxes unsalvaged instead (design D13 of harden-verification-integrity, which
 * removed its in-box discard). And the salvage commit is a closing commit
 * in both media, landed with its register in one ref transaction (design D13 of
 * tighten-spec-contract): this end through {@link WorktreeClosingCommit} with the range left
 * undefended by name ({@link JudgedRange#hostUndefended}), the container end through the pair's owner
 * ({@link PairCommitWrite}) over a judged range ({@link SalvageImport}). A salvage that owes nothing registers nothing at either end, so a
 * tip the gnome wrote is never registered in its place. And in both the salvage stands on the reading it
 * began with (design D7 of fix-torn-pair-read): the pair is read once before anything is decided by it,
 * and a pair that moved since takes no commit made for the older reading. This end then fails; the
 * container end reads the pair again and makes the merge anew, a bounded number of times. Where each script runs and how its commit
 * lands differ and are not part of the pair: this end commits in the task worktree on the host,
 * whose {@code HEAD} is the branch tip by construction, so its commit already stands on the
 * register; the container end runs its script in a salvage helper over the kept box's volume on a
 * resume (design D20 of harden-verification-integrity) and in the run's own live box on a
 * revocation while that box runs, whose {@code HEAD} may stand behind the register, so the factory writes the salvage
 * commit from the box's content ({@link SalvageImport}, design D21). This end needs no mirror of
 * either.
 *
 * <p>Implements FR10 of add-git-workflow; FR5 of harden-task-branch-contract; FR13 of
 * tighten-spec-contract; FR9, FR17 of harden-verification-integrity; FR8, FR12 of
 * fix-torn-pair-read.
 */
public record WorktreeSalvage(GitRunner runner, Path worktreeRoot, ClaimEpochSource epochs)
        implements WorktreeSalvager {

    private static final Logger log = LoggerFactory.getLogger(WorktreeSalvage.class);

    private static final String RESET = "git reset --hard HEAD";

    /**
     * True iff the worktree has any uncommitted change (staged, unstaged, or untracked) relative
     * to its current {@code HEAD}: everything the salvage would stage ({@link RoundStaging#hasLeftovers}).
     */
    public boolean hasLeftovers() {
        return staging().hasLeftovers();
    }

    private RoundStaging staging() {
        return new RoundStaging(runner, worktreeRoot);
    }

    /**
     * Commits any uncommitted leftovers as-is with the fixed salvage message (FR10) — not a round,
     * never recorded in {@code state.json}. A no-op when {@link #hasLeftovers()} is false.
     *
     * @throws GitSalvageFailedException if git refused to read the pair or the tree of the registered
     *     commit, or restoring the factory-owned paths, staging or landing the salvage commit with its
     *     register fails (design D13 of tighten-spec-contract; design D7 of fix-torn-pair-read)
     * @throws BranchTipUnavailableException if one of those two reads was cut off. It is not folded into
     *     {@link GitSalvageFailedException}, because a read that established nothing is a different
     *     verdict from a step that failed ({@link WriteReading}). Neither is read as "no register" or
     *     "no state directory": the dirty working copy's factory files would then ride into the salvage
     *     commit (NFR-R2 of fix-envelope-medium)
     */
    @Override
    public void salvage(String taskId) {
        // Before the question about leftovers: its answer depends on the restore, and the restore on the
        //     register. An envelope the gnome committed is a leftover only once the restore undid it.
        WriteReading.Refusal refusal = (step, unread) -> GitSalvageFailedException.unread(taskId, step, unread);
        RegisterReading reading = WriteReading.begin(runner, worktreeRoot, taskId, refusal);
        EnvelopeRestore envelope = new EnvelopeRestore(runner, worktreeRoot);
        reading.registered().flatMap(at -> envelope.restore(at, refusal)).ifPresent(failure -> {
            throw new GitSalvageFailedException(taskId, "restore of the factory-owned paths", failure);
        });
        if (!hasLeftovers()) {
            return;
        }
        staging().stage().ifPresent(refused -> {
            throw new GitSalvageFailedException(
                    taskId, refused.command(), refused.result().stderr());
        });
        String message = ClaimEpochTrailer.stamp(
                ServiceCommitMessages.salvage(), epochs.epochFor(taskId).orElse(null));
        if (new WorktreeClosingCommit(runner)
                        .commit(worktreeRoot, taskId, message, reading, JudgedRange.hostUndefended(reading))
                instanceof WorktreeClosingCommit.Outcome.Failed failed) {
            throw new GitSalvageFailedException(taskId, failed.step(), failed.evidence());
        }
    }

    /**
     * Resets the worktree to its current {@code HEAD} (the last recorded round's commit),
     * discarding any uncommitted leftovers — tracked changes via {@code reset --hard} and
     * untracked files via {@link RoundStaging#dropUntracked}. A no-op when {@link #hasLeftovers()} is false.
     *
     * <p>{@code HEAD} is read first, by {@link RefLookup#head}. When it names no commit, or git could not
     * say, neither step runs and one WARN gives the reason: the reset would write whatever else is called
     * {@code HEAD}, and the clean alone would delete the untracked half of leftovers nobody replaced. The
     * reset is given the word {@code HEAD} and not the id read, since {@code reset --hard <id>} moves the
     * branch, and could move it back over a commit that landed in between.
     */
    @Override
    public void discard() {
        try {
            VerifiedTip.checkedOut(new RefLookup(runner).head(worktreeRoot));
        } catch (BranchTipUnavailableException unread) {
            stepFailed(RESET, "was not run, and neither was 'git clean -fd'", String.valueOf(unread.getMessage()));
            return;
        }
        if (!hasLeftovers()) {
            return;
        }
        GitCommandResult reset = runner.run(worktreeRoot, "reset", "--hard", "HEAD");
        if (reset.exitCode() != 0) {
            discardStepFailed(RESET, reset);
        }
        staging().dropUntracked().ifPresent(refused -> discardStepFailed(refused.command(), refused.result()));
    }

    private static void discardStepFailed(String step, GitCommandResult result) {
        stepFailed(step, "exited " + result.exitCode(), result.stderr().forLog());
    }

    /**
     * The one line of a discard that did not happen. Best effort: a discard that fails never fails the
     * run. But a step that did not run leaves the very leftovers the discard exists to remove, so the
     * next round starts on a working copy nobody expects (FR5 of harden-logging-observability).
     */
    private static void stepFailed(String step, String what, String evidence) {
        // throwable-not-subject: git reported a status, or the refusal whose message is the evidence.
        log.warn(
                OperatorEvent.WORKTREE_DISCARD_STEP_FAILED.head()
                        + "discard step '{}' {}; any uncommitted leftovers stay in the worktree: {}",
                step,
                what,
                evidence);
    }
}
