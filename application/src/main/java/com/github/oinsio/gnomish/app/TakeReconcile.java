package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.DoNotMutate;
import com.github.oinsio.gnomish.app.port.git.ParkDeliveryVerdict;
import com.github.oinsio.gnomish.app.port.git.RecordedRoundsRead;
import com.github.oinsio.gnomish.app.port.git.TaskBranchGit;
import com.github.oinsio.gnomish.app.port.git.TaskGit;
import com.github.oinsio.gnomish.app.take.ParkTransition;
import com.github.oinsio.gnomish.app.take.TakeResult;
import com.github.oinsio.gnomish.app.take.TerminalWriteRetry;
import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome;
import com.github.oinsio.gnomish.domain.engine.TaskOutcome;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import org.jspecify.annotations.Nullable;

/**
 * Reconcile-on-resume at the head of the claim path (FR10, D10, NFR-C1): when a just-claimed task's
 * branch records a terminal outcome whose tracker counterpart never landed, complete the deferred
 * tracker write and end — running zero engine rounds, so a dead tracker or a dead instance costs
 * bookkeeping, never a repeated (paid) gnome run.
 *
 * <p>Only the {@code Completed} -> deferred-finish case is reconciled here, and it is the M4
 * deliverable. It is the one branch outcome that is unambiguously terminal: a {@code Completed} task
 * has no legitimate resume, so a branch that recorded {@code Completed} while the tracker is still
 * open (anything but {@code Finished}) always means "the finish write is pending", never "re-run".
 * The {@code Completed} cleanup commit (FR15 of add-git-workflow) removed {@code .gnomish-task/}
 * from the branch tip, so {@link ResumeMechanics#loadBranch} finds no live {@code task.json} and
 * reports the branch as delivered-and-cleaned; the delivered state is recovered from
 * branch history via the {@link TaskBranchGit} port and posted through the very same {@link
 * TakeFinishReport#finish} a fresh completion uses — identical report text, identical {@link
 * TakeResult.Delivered}, identical {@link com.github.oinsio.gnomish.app.take.ClaimGuard} "claim
 * still ours" pre-write guard (task 6.3). The guard is what makes the deferred write safe against a
 * racing takeover: if the claim moved on (e.g. the task is already {@code Finished}, or a successor
 * now holds it), the finish is skipped rather than clobbering the successor's state, and the run
 * still returns {@code Delivered} (the branch already carries the delivered outcome).
 *
 * <p>The {@code Escalated}/{@code Paused} -> deferred-park cases are reconciled by {@link
 * #deliverPark} (task 6.5). {@code resumeExisting} runs only after {@code tracker.claim} has already
 * succeeded, so the tracker's current state is always {@code Working} held by this instance here and
 * says nothing about the park. The durable "tracker-write pending" marker on the branch ({@code
 * task.json}, {@link com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore#confirmTerminalWrite})
 * says only that the park's <em>receipt</em> is owed: the outcome record (the {@code End} of the
 * task run, {@code TaskRepository#apply}) sets it when a park is
 * recorded and clears it once the park write confirms, so a kill after the tracker write and before
 * the receipt leaves exactly the branch a write that never happened leaves. A set marker therefore
 * cannot by itself tell an orphaned park (the write never landed → the claim went stale → a reaper
 * returned it to {@code Ready} → it was re-claimed) from a landed park whose receipt was lost (a
 * human answered and returned it). The tracker's <b>tenure boundary</b> — the thread's last boundary
 * marker, whatever claims follow it — does: {@code PARK} means the park landed, so {@link
 * com.github.oinsio.gnomish.app.take.ParkLanding#confirmFromHistory} records the receipt and the
 * ordinary resume consumes the human's reply; {@code STALE_CLAIM_REMOVED} or none means it did not,
 * so the deferred park is fired here with zero engine rounds (FR2 of
 * fix-terminal-receipt-convergence). A cleared marker means the park landed and its receipt too; a
 * {@code DecisionNeeded} the human already answered resumes through {@link TakeDecisionResume}
 * rather than being wrongly re-parked (see {@code InMemoryTakeLifecycleEscalateResumeSpec}).
 *
 * <p>A deferred checkpoint park lists the rounds its branch records through the same {@link
 * TakePauseExit} a fresh one uses, built over the task-git bundle this reconcile holds (FR24 of
 * harden-verification-integrity).
 *
 * <p>Implements FR10, D10, NFR-C1 of add-claim-heartbeat; FR2 of fix-terminal-receipt-convergence;
 * FR24 of harden-verification-integrity.
 */
final class TakeReconcile {

    private final TakePauseExit pauseExit;

    /** @param git the task-git capability set the recorded rounds are read through; never null */
    TakeReconcile(TaskGit git) {
        this.pauseExit = new TakePauseExit(new RecordedRoundsRead(git.store()));
    }

    /**
     * Posts the deferred park for an {@code Escalated}/{@code Paused} branch whose "tracker-write
     * pending" marker is still set (the park write never landed), running no engine round: the park
     * is reconstructed from the branch's own recorded outcome ({@code task.json}) and final state
     * ({@code state.json}) and re-sent through the same {@link TakeEscalationExit}/{@link
     * TakePauseExit} exit a fresh park uses — including the {@link
     * com.github.oinsio.gnomish.app.take.ClaimGuard} pre-write guard, the bounded {@link
     * TerminalWriteRetry}, and the marker-clearing {@code confirmTerminalWrite} on confirmation — so
     * a reconcile that races a takeover cannot clobber a successor (FR10, D10, NFR-C1).
     *
     * <p>Implements FR10, D10, NFR-C1 of add-claim-heartbeat.
     *
     * <p>Mode-independent (design D8 of add-serve-sandbox-lifecycle): the park is rebuilt from the
     * branch's own facts and the tracker write is the whole action, so host and container mode
     * differ only in where {@code finalState} was read from and how the marker is cleared — both
     * modes do clear it now (FR10, D12 of harden-task-branch-contract), so a re-delivered park
     * settles instead of returning on every later resume.
     *
     * @param branch the resumed branch: recorded park outcome, escalation report, branch name
     * @param finalState the branch's last durably recorded state, read by the caller's mechanics
     * @param clearMarker clears the durable "tracker-write pending" marker once the write confirms
     * @param order the take order of the just-claimed task: the tracker the deferred park is made
     *     through, the task's identity, and this instance's identity for the pre-write claim check;
     *     never null
     * @param parkDelivery the caller's delivery-fence verdict for this branch (FR4, FR5 of
     *     fix-lifecycle-push). The resume-start touchpoint has already tried to bring origin up to
     *     the tip on the way in, but that catch-up is best-effort and swallows its failure — so the
     *     fence still runs before this write, and an {@code Undelivered} verdict puts the
     *     origin-behind line in the re-posted park report exactly as a fresh park does. A caller
     *     with no fence to run (container mode, whose pushes are best-effort throughout) passes
     *     {@link ParkDeliveryVerdict.Delivered}
     * @param retry the bounded terminal-write retry the deferred park runs under, the slot
     *     wiring's (FR18 of supervise-daemon-loops-and-embed-dashboard); never null
     * @return the {@link TakeResult.AwaitingHuman} the deferred park produced; never null
     */
    TakeResult deliverPark(
            ResumedBranch branch,
            TaskState finalState,
            Runnable clearMarker,
            TakeOrder order,
            ParkDeliveryVerdict parkDelivery,
            TerminalWriteRetry retry) {
        // A recovered park: its intent is already on the branch, so the protocol probes the tracker
        // before re-driving the write and adds no duplicate artifact (FR10).
        var transition = new ParkTransition.Recovered(parkDelivery, clearMarker);
        if (branch.outcome() instanceof RecordedOutcome.Paused(var passedStage)) {
            // A recovery path: the context is the branch's, read through the mapper (D15).
            var pausedOutcome = new TaskOutcome.Paused(finalState, branch.context(), passedStage);
            return pauseExit.finish(pausedOutcome, branch.branchName(), order, retry, transition);
        }
        // The only remaining park kind is Escalated: resumeExisting calls deliverPark solely for an
        // Escalated/Paused branch, and the outcome record always records lastEscalation alongside an
        // Escalated outcome — so the report is present. The instanceof pattern above already handles
        // a null outcome (it simply doesn't match), so no explicit null case is needed here.
        var escalated = new TaskOutcome.Escalated(
                finalState, branch.context(), requireEscalationReport(branch.lastEscalation()));
        return TakeEscalationExit.exit(escalated, order, retry, transition);
    }

    // PIT M4 documented exception: @DoNotMutate — the null branch is provably unreachable on the
    // deliverPark path (an Escalated branch always carries its escalation report; see
    // TaskRun#handle of an End), so no unit test can drive report == null here; the non-null
    // path is exercised by the deferred-park reconcile lifecycle spec. Isolated to its own method so
    // this defensive check has nowhere to hide as a false SURVIVED against the reconcile logic.
    @DoNotMutate
    private static EscalationReport requireEscalationReport(@Nullable EscalationReport report) {
        if (report == null) {
            throw new IllegalStateException("an Escalated park branch must carry its escalation report");
        }
        return report;
    }
}
