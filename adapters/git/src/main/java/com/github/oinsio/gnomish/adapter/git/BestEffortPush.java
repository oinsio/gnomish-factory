package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.git.TaskIdSanitizer;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import java.nio.file.Path;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Best-effort push of the task branch to {@code origin} after a round commit (design D11): the
 * round commit already made the round durable locally, so a push is never load-bearing for
 * correctness — it only shortens how long work can go un-mirrored. With no {@code origin} remote
 * configured, the run is purely local and this is a silent no-op (FR11: "no warnings"). With
 * {@code origin} configured, a failed push logs one WARN carrying taskId/stage/round context
 * (NFR-O2) and returns normally; it never throws and never retries.
 *
 * <p>Push is the adapter's exclusive responsibility, coded in factory logic — never expressed as
 * rules for the gnome (NFR-S1). Three hard rules apply, none of which ever throw or abort the
 * round — every failure mode here is a skip-or-WARN:
 *
 * <ul>
 *   <li>the push uses the exact refspecs of the task branch and its register, never a
 *       bare branch name that relies on git's implicit refspec inference — the command itself
 *       comes from the shared {@link ClosingPush}, and the no-origin precondition from {@link
 *       OriginRemote} (design D2 of fix-lifecycle-push), so this class holds policy only;
 *   <li>{@code --force} / {@code --force-with-lease} are never used; a non-fast-forward rejection
 *       is just another failed push — one WARN, no retry;
 *   <li>the push only runs once the preconditions it depends on are freshly confirmed: {@code
 *       HEAD} is still on the task branch, and the previous tip is an ancestor of the tip the caller
 *       read or landed ({@link TipAdvance}). Both checks are delegated to {@link HostBranchProbe}'s non-throwing queries so this
 *       class never duplicates the underlying git commands. A failed precondition skips the push
 *       with a WARN instead of attempting it, and a {@code HEAD} git could not read is one of them,
 *       with a WARN of its own that carries git's reason. The boundary that already ran inside {@link
 *       GitAttemptPersistence#persist} remains the authoritative verdict for the round itself.
 * </ul>
 *
 * <p>A push that was killed on its deadline or cut short by a shutdown is not a failed push: it
 * says so in its own words through {@link PushOutcome}, so an operator reading the WARN can tell a
 * remote that rejected the push from one that never answered and from a factory that was stopping
 * (UX3 of bound-subprocess-commands). The discipline is unchanged either way — still one WARN,
 * still no retry, still no throw.
 *
 * <p>Two push points share this policy, and push the same pair (design D25 of
 * harden-verification-integrity): the host round close (from {@link GitAttemptPersistence}), whose
 * round commit landed with its register in one ref transaction ({@link WorktreeClosingCommit}), and
 * the host mid-round poll (from {@link MidRoundPushListener}), whose gnome commits moved no register.
 * Both send the branch and the register in one atomic push ({@link ClosingPush}): at a mid-round
 * push the register still names the last closing commit, so origin's copy of it is unchanged when
 * the last closing push landed and delivered with that commit when it did not. The preconditions
 * above concern {@code HEAD} and the branch only, and run before the push, whatever it carries.
 *
 * <p>Implements FR11, NFR-O2, NFR-S1 of add-git-workflow; FR8, NFR-O2, UX3 of
 * bound-subprocess-commands; FR13 of tighten-spec-contract; FR21 of harden-verification-integrity;
 * FR12 of fix-torn-pair-read.
 */
final class BestEffortPush {

    private static final Logger log = LoggerFactory.getLogger(BestEffortPush.class);

    private final OriginRemote origin;
    private final ClosingPush push;

    BestEffortPush(GitRunner runner) {
        this.origin = new OriginRemote(runner);
        this.push = new ClosingPush(runner);
    }

    /**
     * Pushes {@code branch} with its register to {@code origin} in {@code worktreeRoot}, atomically
     * under the exact refspecs, if: {@code origin} is configured, {@code probe} reports
     * {@code HEAD} is still on {@code branch}, and {@code advance} is a descent. Otherwise does nothing but log a WARN (or, with no {@code origin} configured,
     * does nothing at all — silent, per FR11). Never throws, never retries, never forces.
     *
     * @param taskId the task whose branch is being pushed: names the register, and the WARN log
     *     context
     * @param stage the current stage name, for the WARN log context
     * @param round the current round number, for the WARN log context
     * @param worktreeRoot the task worktree; git commands run with this path as {@code cwd}
     * @param branch the task branch name to push, e.g. {@link TaskIdSanitizer#branchName}
     * @param probe supplies the non-throwing branch/ancestry precondition queries
     * @param advance the move the push follows; its target must descend from its origin
     */
    void pushBestEffort(
            String taskId,
            String stage,
            int round,
            Path worktreeRoot,
            String branch,
            HostBranchProbe probe,
            TipAdvance advance) {
        if (!origin.isConfigured(worktreeRoot)) {
            return;
        }

        switch (probe.headPosition()) {
            case HeadPosition.OnBranch ignored -> {}
            case HeadPosition.OffBranch ignored -> {
                log.warn(
                        OperatorEvent.PUSH_SKIPPED_HEAD_OFF_BRANCH.head()
                                + "push skipped: taskId={}, stage={}, round={}, branch={}, reason=HEAD is not on the task branch",
                        taskId,
                        stage,
                        round,
                        branch);
                return;
            }
            case HeadPosition.Unread unread -> {
                log.warn(
                        OperatorEvent.PUSH_SKIPPED_HEAD_UNREAD.head()
                                + "push skipped: taskId={}, stage={}, round={}, branch={}, reason=HEAD could not be read: {}",
                        taskId,
                        stage,
                        round,
                        branch,
                        unread.reason().forLog());
                return;
            }
        }

        if (!probe.isAncestor(advance.from(), advance.to())) {
            log.warn(
                    OperatorEvent.PUSH_SKIPPED_TIP_NOT_ANCESTOR.head()
                            + "push skipped: taskId={}, stage={}, round={}, branch={}, reason=previous tip {} is not an"
                            + " ancestor of {}",
                    taskId,
                    stage,
                    round,
                    branch,
                    advance.from(),
                    advance.to());
            return;
        }

        GitCommandResult result = push.push(worktreeRoot, taskId);
        String outcome = PushOutcome.describe("push", result);
        if (outcome != null) {
            log.warn(
                    OperatorEvent.PUSH_FAILED.head() + "{}: taskId={}, stage={}, round={}, branch={}, stderr={}",
                    outcome,
                    taskId,
                    stage,
                    round,
                    branch,
                    result.stderr().forLog());
        }
    }
}
