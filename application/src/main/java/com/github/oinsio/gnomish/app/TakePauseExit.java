package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.git.ParkDeliveryVerdict;
import com.github.oinsio.gnomish.app.port.git.RecordedRoundsRead;
import com.github.oinsio.gnomish.app.port.tracker.ParkReason;
import com.github.oinsio.gnomish.app.port.tracker.TaskRef;
import com.github.oinsio.gnomish.app.port.tracker.Tracker;
import com.github.oinsio.gnomish.app.take.GuardedPark;
import com.github.oinsio.gnomish.app.take.ParkTransition;
import com.github.oinsio.gnomish.app.take.TakeOutcomeMapper;
import com.github.oinsio.gnomish.app.take.TakeResult;
import com.github.oinsio.gnomish.app.take.TerminalWriteRetry;
import com.github.oinsio.gnomish.domain.engine.TaskOutcome;
import com.github.oinsio.gnomish.status.ReportPlane;
import com.github.oinsio.gnomish.status.StatusLawReading;
import com.github.oinsio.gnomish.status.TrackerReport;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Closes the gap {@link TakeOutcomeMapper} deliberately leaves open for a fresh {@code Paused}
 * outcome: {@link TakeOutcomeMapper#map} decides only the {@link ParkReason#CHECKPOINT} and
 * produces placeholder report text, never calling the tracker — this class renders the real,
 * operator-facing checkpoint report and performs the actual {@link Tracker#park(TaskRef,
 * ParkReason, String)} call, so a {@code take} run ends identically with or without a TTY (design
 * D12), mirroring how {@link TakeEscalationExit} closes the {@code Escalated} gap (task 5.8) and
 * {@link TakeFinishReport} the {@code Completed} gap (task 5.11). Without this call a manual
 * checkpoint exited with code 11 but the task stayed {@code Working} in the tracker, violating the
 * tracker-port "Outcome-to-transition mapping" scenario ({@code Paused} SHALL appear as {@code
 * AwaitingHuman(checkpoint)}).
 *
 * <p>The report is {@link TrackerReport}'s text — the task's head block and the rounds the task
 * branch records, every stage up to the gate (FR24, design D5 as amended 2026-12-05 of
 * harden-verification-integrity) — plus a line naming the stage that passed and triggered the
 * checkpoint, the {@code Signal:} lines a human may give there, and a return-path sentence. A
 * checkpoint resumes on the human returning the task to ready; a reply is optional, and one that is
 * given is recorded with the approval ({@link TakeCheckpointReturn}). The rounds are read
 * through {@link RecordedRoundsRead}, a field of this exit, never from the paused state, which holds
 * the gate stage's rounds only — the same read {@link TakeFinishReport} makes for a completion.
 * The head block shows the visit, the transition counts and the gate's pending signal against the
 * law of this run (design D21 of add-signal-transitions).
 *
 * <p>Implements FR13, FR18, D12 of add-tracker-port; FR24 of harden-verification-integrity; FR16 of
 * add-signal-transitions.
 */
final class TakePauseExit {

    private static final Logger log = LoggerFactory.getLogger(TakePauseExit.class);

    private static final String CHECKPOINT_RETURN_PATH =
            "Review the work, then move the task back to ready to continue. A reply in the tracker is optional and is"
                    + " recorded as a decision.";

    private final RecordedRoundsRead rounds;

    /** @param rounds the read of the rounds the task branch records; never null */
    TakePauseExit(RecordedRoundsRead rounds) {
        this.rounds = rounds;
    }

    /**
     * Parks {@code paused} on the tracker as {@code AwaitingHuman(CHECKPOINT)} with a rendered
     * checkpoint report, then returns the matching {@link TakeResult.AwaitingHuman} (FR13, FR18,
     * D12).
     *
     * <p>The {@code tracker.park} write is git-unfenced, so it is guarded by {@link
     * GuardedPark#attempt}, which precedes it with the claim-still-ours check (FR7, design D6 of
     * add-claim-heartbeat): when the claim was reaped or taken over mid-run, the checkpoint park is
     * skipped with a WARN rather than overwriting the new holder's tracker state — the run still
     * returns the mapped {@link TakeResult.AwaitingHuman}.
     *
     * <p>Implements FR13, FR18, D12 of add-tracker-port; FR7 of add-claim-heartbeat.
     *
     * @param paused the fresh engine checkpoint pause to exit the run with, whose final context —
     *     every decision up to the end of this run, the run's own included — the report lists (D15 of
     *     add-decision-arbiter); never null
     * @param branchName the task branch's short name, appended as a report line; never null
     * @param order the take order whose task is parked: its tracker, the task's identity, and this
     *     instance's identity for the pre-write claim check; never null
     * @param retry the bounded terminal-write retry the park runs under — the caller's, built on
     *     the composition root's time source (FR18 of supervise-daemon-loops-and-embed-dashboard);
     *     never null
     * @return the {@link TakeResult.AwaitingHuman} the park call was made with; never null
     */
    TakeResult finish(TaskOutcome.Paused paused, String branchName, TakeOrder order, TerminalWriteRetry retry) {
        return finish(
                paused,
                branchName,
                order,
                retry,
                // The caller of this convenience overload has already recorded the outcome commit, so
                // the intent here is only the delivery verdict it fenced with — a fresh write either
                // way, which is what keeps it from spending a probe read (FR10).
                new ParkTransition.Fresh(ParkDeliveryVerdict.Delivered::new, () -> {}));
    }

    /**
     * As {@link #finish(TaskOutcome.Paused, String, TakeOrder, TerminalWriteRetry)}, but
     * wraps the git-unfenced checkpoint {@code tracker.park} write in {@code retry} via {@link
     * GuardedPark#attempt} — a tracker outage is retried with backoff for the bounded hold-the-slot
     * period (FR10, D10, NFR-R3 of add-claim-heartbeat) — running {@code transition}'s receipt once
     * (and only once) the park has landed, clearing the branch's durable "tracker-write pending"
     * marker so a later resume reads the checkpoint park as settled. On give-up the marker is left
     * set and an ERROR names the unreconciled checkpoint park; reconcile-on-resume completes it
     * later. When the pre-write claim-still-ours check shows the claim moved, neither the park nor
     * its receipt runs (the marker stays for the successor's reconcile, never clobbering its state).
     *
     * <p>Implements FR13, FR18, D12 of add-tracker-port; FR7, FR10, D10, NFR-R3 of add-claim-heartbeat.
     *
     * <p>The report gains one extra line when the pre-park delivery fence could not bring origin up
     * to the recorded checkpoint (FR5, UX2 of fix-lifecycle-push): the park still lands, and the
     * human reading it learns the remote does not yet carry the branch named above it.
     *
     * @param retry the bounded terminal-write retry the park is made through; never null
     * @param transition the park's branch-side steps (FR10 of harden-task-branch-contract): a fresh
     *     checkpoint park records its outcome commit and fences its delivery here; a recovered one
     *     carries the verdict its caller's fence already produced and probes the tracker before
     *     re-driving the write. Either way the receipt clears the branch's pending marker once the
     *     park lands
     */
    TakeResult finish(
            TaskOutcome.Paused paused,
            String branchName,
            TakeOrder order,
            TerminalWriteRetry retry,
            ParkTransition transition) {
        // Read before the transition's intent, the park's outcome commit: the gate's round commit
        // already carries its record (design D5 as amended 2026-12-05).
        var state = paused.finalState();
        var recorded = rounds.read(order.run().cloneDir(), order.taskId());
        String checkpoint = TerminalOutcomeRender.checkpointLine(
                // The stage name is read back from the task branch, and this sentence goes to the tracker.
                ReportPlane.COMMENT.field(UntrustedText.branchDocument(paused.passedStage())));
        var report = TrackerReport.of(
                paused.finalContext(),
                state,
                new StatusLawReading.OfRun(order.run().definition()),
                recorded);
        String signals =
                TransitionStoppedRender.signalLines(order.run().definition().findStage(paused.passedStage()));
        String trailer = "\nBranch: " + branchName + "\n\n" + checkpoint + "\n"
                + (signals.isEmpty() ? "" : signals + "\n") + CHECKPOINT_RETURN_PATH;
        // The delivery note is a part of the fit, after the return path (D16 as amended 2026-12-07 of
        // add-decision-arbiter).
        String reportText = GuardedPark.attempt(
                order,
                ParkReason.CHECKPOINT,
                note -> report.render(trailer, note),
                retry,
                transition,
                log,
                "checkpoint park");
        return new TakeResult.AwaitingHuman(paused.finalState(), ParkReason.CHECKPOINT, reportText);
    }
}
