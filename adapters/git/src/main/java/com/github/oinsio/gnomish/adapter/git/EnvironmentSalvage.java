package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.port.git.GitSalvageFailedException;
import com.github.oinsio.gnomish.app.port.git.TaskSalvage;
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import com.github.oinsio.gnomish.sandbox.ProcessStartException;
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment;
import com.github.oinsio.gnomish.sandbox.environment.DockerUnavailableException;
import com.github.oinsio.gnomish.subprocess.Termination;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The sandboxed realization of {@link TaskSalvage} (FR6, git-task-persistence
 * "Salvage of interrupted rounds"): uncommitted leftovers of an interrupted
 * round are committed <em>inside the environment</em> it is handed, via {@code exec} — as a
 * service commit that is not a round — and harvested to the factory clone. On a resume that
 * environment is a salvage helper over the kept box's volume, never the old box, which is not
 * started again (design D20 of harden-verification-integrity); on a revocation it is the run's
 * own live box. The script is the same in both.
 * What reaches the branch is not that commit: the box's {@code HEAD} is harvested to the task's
 * quarantine and the factory writes the salvage commit from its content ({@link SalvageImport},
 * design D21 of harden-verification-integrity), so a box behind the register is salvaged onto it.
 * Factory-invoked in-box git always runs with hooks disabled at argv level
 * ({@code -c core.hooksPath=}), so a gnome-planted hook cannot ride the salvage
 * (D16); the commit identity was set at seed time.
 *
 * <p><b>Lost-environment fallback</b>: when the environment no longer answers —
 * the container or volume is gone, exec cannot start, the harvest transport
 * dies — salvage degrades to a WARN and returns, and resume continues from the
 * last harvested branch state, losing at most the uncommitted tail and never
 * corrupting recorded rounds. Two failures deliberately do <em>not</em>
 * degrade: {@link DockerUnavailableException} (the runtime itself is down — an
 * infrastructure failure that must retry or escalate cannot-execute, not
 * silently drop work) and a refused harvest — an object git's validation
 * refused ({@link HarvestRefusedException}), or a box range that changed a factory-owned path
 * ({@link RoundBoundaryViolationException}): the existing violation, never a loss.
 *
 * <p>What is owed is read from the box's {@code HEAD} against the branch, never from whether its
 * working copy is dirty: the script runs and the {@code HEAD} is harvested on every pass, so a pass
 * killed between the helper's commit and the landing is finished by the next one, and a landed
 * salvage owes nothing (design D9, D21 of harden-verification-integrity).
 *
 * <p>{@code --discard-work} ({@link #discard}) instead resets the working copy
 * to the last recorded round: the caller disposes this environment and
 * materializes a fresh one from the branch, so there is nothing to reset
 * in-box; the method exists for symmetry with {@link WorktreeSalvage#discard}
 * and degrades the same way.
 *
 * <p>The factory's own {@code .gnomish-task/} files are restored from the in-box HEAD before
 * anything is staged, per the shared ownership policy in {@link FactoryOwnedPaths} (FR5, design
 * D11 of harden-task-branch-contract): only gnome-owned work files ride a salvage commit.
 *
 * <p>Kept in sync with {@link WorktreeSalvage}: both must produce a salvage commit carrying the
 * claim-epoch trailer, restore the factory-owned paths before staging — here from the {@code HEAD}
 * of the working copy the script runs over (a kept box's volume, mounted in a salvage helper), with
 * the import refusing a box range that changed an owned path and a merge that would; there from the
 * registered commit itself — and, past the guard that tolerates a base with no state directory, FAIL
 * the salvage when that restore fails, rather than letting the working copy's factory files ride
 * into the commit. Their degrade paths are symmetric too: a discard that cannot reach or reset its
 * working copy leaves the leftovers in place, and both ends say so at WARN (FR5 of
 * harden-logging-observability). And the salvage commit is a closing commit in both media, landed
 * with its register in one ref transaction (design D13 of tighten-spec-contract): the host end
 * through {@link WorktreeClosingCommit}, this end through the pair's owner ({@link PairCommitWrite}),
 * the factory writing it from the box's content on the tip, over the range above the register it
 * judged first ({@link SalvageImport}, design D21, D22 of harden-verification-integrity). A salvage that owes nothing registers nothing at either end, so a
 * tip the gnome wrote is never registered in its place. Where each script runs and how its commit
 * lands are not part of the pair: there in the task worktree on the host, whose {@code HEAD} is the
 * branch tip by construction, so its commit already stands on the register; here in the environment
 * handed in — a salvage helper on a resume (design D20), the live box on a revocation — whose
 * {@code HEAD} may stand behind the register, so its content is merged onto it. The host end needs no
 * mirror of either change.
 *
 * <p>Implements FR6 of add-sandbox-core; FR5 of harden-task-branch-contract; FR13 of
 * tighten-spec-contract; FR9, FR17, NFR-R6 of harden-verification-integrity.
 *
 * @param environment where the script runs and the {@code HEAD} is harvested from
 * @param epochs the tenure the script's commit is stamped with
 * @param landing the import that writes the salvage commit from the harvested {@code HEAD}
 */
public record EnvironmentSalvage(TaskExecutionEnvironment environment, ClaimEpochSource epochs, SalvageImport landing)
        implements TaskSalvage {

    private static final Logger log = LoggerFactory.getLogger(EnvironmentSalvage.class);

    private static final String STATUS = "git status --porcelain";

    // The exit code COMMIT_SCRIPT reports when the restore left nothing to commit. Git itself exits
    // with 1, 128 or 129 on failure, never 3, so the code cannot be confused with a failed commit.
    private static final int NOTHING_LEFT = 3;

    // The state directory, the pathspec and the commit message travel as positional args ($1-$3),
    // never string-interpolated into the script, so none of them can carry a shell metacharacter
    // that alters the command — the same defense-in-depth pattern InBoxPendingCommit
    // and EnvironmentRoundSnapshot use for factory-authored content. It also removes the last
    // place a claim-epoch trailer's embedded newline had to survive shell quoting: a positional
    // argument carries it verbatim with no quoting rule to get right.
    private static final String COMMIT_SCRIPT = "if git cat-file -e \"HEAD:$1\" 2>/dev/null; then"
            + " git -c core.hooksPath= checkout HEAD -- \"$1\" \"$2\" || exit 1;"
            + " git clean -fd -- \"$1\" \"$2\" >/dev/null || exit 1;"
            + " fi;"
            + " [ -n \"$(git status --porcelain)\" ] || exit " + NOTHING_LEFT + ";"
            + " git add -A && git -c core.hooksPath= commit -m \"$3\"";

    /**
     * The in-box salvage script: put the factory-owned {@code .gnomish-task/} paths back the way
     * the in-box {@code HEAD} has them, then commit whatever the gnome left (FR5, design D11 of
     * harden-task-branch-contract). The ownership policy is the same constant the host {@link
     * WorktreeSalvage} reads, so the two media cannot drift apart.
     *
     * <p>A tip carrying no state directory has nothing of the factory's to restore, so both restore
     * commands run only behind a {@code cat-file -e} guard on the state directory — and past that
     * guard a failing restore exits the script non-zero, failing the salvage. Swallowing it would
     * be silent, not harmless: the {@code git add -A} below stages whatever the restore failed to
     * put back, so a half-written {@code state.json} would ride into the salvage commit. The host
     * twin {@link WorktreeSalvage#salvage} makes the same guarded-then-fatal distinction. The
     * leftovers are re-probed afterwards, because a working copy whose only dirt WAS a factory file
     * has nothing left to commit — and {@code git commit} with an empty index is a failure, not a
     * no-op. That outcome exits with {@link #NOTHING_LEFT}, so the caller knows no salvage commit
     * exists — and the {@code HEAD} is still harvested and read, since a commit an earlier, killed
     * pass made may be all there is to import (design D21 of harden-verification-integrity).
     *
     * <p>The commit message is stamped with the claim epoch trailer (FR13 of
     * harden-task-branch-contract), same as the host {@link WorktreeSalvage}. Script text and data
     * are kept apart: {@link #COMMIT_SCRIPT} is a fixed constant and the state directory, the
     * pathspec and the stamped message reach it as {@code $1}-{@code $3}, so nothing the factory
     * computes is ever concatenated into shell source. The host twin needs no mirrored change —
     * it already passes the same values as argv to {@code git} directly and runs no shell at all.
     *
     * @return the positional arguments for {@link #COMMIT_SCRIPT}, starting with the {@code $0}
     *     script name the shell expects before {@code $1}
     */
    private List<String> commitArguments(String taskId) {
        List<String> arguments = new ArrayList<>();
        arguments.add("gnomish");
        arguments.addAll(FactoryOwnedPaths.pathspec());
        arguments.add(ClaimEpochTrailer.stamp(
                ServiceCommitMessages.salvage(), epochs.epochFor(taskId).orElse(null)));
        return List.copyOf(arguments);
    }

    /**
     * True iff the in-box working copy has any uncommitted change. A dead
     * environment reports {@code false} — there is nothing reachable to salvage.
     */
    public boolean hasLeftovers() {
        try {
            InBoxGitCommand.Outcome status = exec(STATUS);
            return status.succeeded() && !status.output().isBlank();
        } catch (ProcessStartException | UncheckedIOException e) {
            log.warn(
                    OperatorEvent.SALVAGE_PROBE_UNREACHABLE.head() + "salvage probe could not reach the environment",
                    e);
            return false;
        }
    }

    @Override
    public void salvage(String taskId) {
        salvageHarvested(taskId);
    }

    /**
     * {@link #salvage}, answering what it came to: the box's content landed on the branch, owed
     * nothing, was superseded by the branch, or could not be read from a lost environment (design
     * D21 of harden-verification-integrity).
     *
     * @param taskId the task whose leftovers are salvaged
     * @return the outcome; {@link SalvageOutcome#settled()} says whether the box may go
     * @throws RoundBoundaryViolationException if the box's range changed a factory-owned path
     * @throws GitSalvageFailedException if the script's commit failed, or git could not judge the
     *     import
     */
    public SalvageOutcome salvageHarvested(String taskId) {
        try {
            // Reachability only: a working copy git cannot even read is an environment gone, while a
            // clean one still has its HEAD harvested and read, since dirt decides nothing (D21).
            if (!exec(STATUS).succeeded()) {
                return lost(taskId, null);
            }
            InBoxGitCommand.Outcome commit = exec(COMMIT_SCRIPT, commitArguments(taskId));
            boolean nothingLeft = commit.termination() == Termination.EXITED && commit.exitCode() == NOTHING_LEFT;
            if (!nothingLeft && !commit.succeeded()) {
                throw new GitSalvageFailedException(taskId, "in-box salvage commit", commit.output());
            }
        } catch (ProcessStartException | UncheckedIOException e) {
            return lost(taskId, e);
        }
        if (!harvestLossTolerant(taskId)) {
            return SalvageOutcome.ENVIRONMENT_LOST;
        }
        return landing.importHarvested(taskId);
    }

    /** The environment stopped answering before the commit: one WARN, and nothing read from it. */
    private SalvageOutcome lost(String taskId, @Nullable Exception cause) {
        log.warn(
                OperatorEvent.SALVAGE_SKIPPED_ENVIRONMENT_LOST.head()
                        + "salvage skipped for taskId={}: environment lost, continuing from the last harvested state",
                taskId,
                cause);
        return SalvageOutcome.ENVIRONMENT_LOST;
    }

    /** Resets the in-box working copy to {@code HEAD}, discarding leftovers; degrades like salvage. */
    public void discard() {
        try {
            exec("git reset --hard HEAD && git clean -fd");
        } catch (ProcessStartException | UncheckedIOException e) {
            log.warn(
                    OperatorEvent.DISCARD_SKIPPED_ENVIRONMENT_LOST.head()
                            + "discard skipped: environment lost, uncommitted leftovers stay in the box",
                    e);
        }
    }

    /**
     * Harvest after the salvage commit: a refused harvest (rewritten history)
     * and a runtime outage propagate; a plain transport failure means the
     * environment died between commit and fetch — WARN and continue from the
     * last harvested state (FR6).
     */
    private boolean harvestLossTolerant(String taskId) {
        try {
            environment.harvest();
            return true;
        } catch (HarvestFailedException e) {
            log.warn(
                    OperatorEvent.SALVAGE_HARVEST_FAILED.head()
                            + "salvage harvest failed for taskId={}: environment lost, continuing from the last harvested"
                            + " state",
                    taskId,
                    e);
            return false;
        }
    }

    // Drained concurrently with the supervised wait (FR2, FR11 of bound-subprocess-commands), and
    // routed through the medium's one outcome seam (D14): an interrupted wait comes back named as
    // an unsuccessful outcome, so this file classifies no exception type of its own. A lost
    // environment is not a termination — the command never ran — so ProcessStartException and a
    // broken stream still propagate to the degrade-and-WARN handlers above.
    private InBoxGitCommand.Outcome exec(String script) {
        return exec(script, List.of());
    }

    private InBoxGitCommand.Outcome exec(String script, List<String> arguments) {
        return new InBoxGitCommand(environment).run("in-box salvage command", script, arguments);
    }
}
