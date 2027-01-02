package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.git.RecordedRoundsRead;
import com.github.oinsio.gnomish.app.port.tracker.TaskRef;
import com.github.oinsio.gnomish.app.port.tracker.Tracker;
import com.github.oinsio.gnomish.app.take.ClaimGuard;
import com.github.oinsio.gnomish.app.take.FinishEffect;
import com.github.oinsio.gnomish.app.take.FinishTransition;
import com.github.oinsio.gnomish.app.take.TakeOutcomeMapper;
import com.github.oinsio.gnomish.app.take.TakeResult;
import com.github.oinsio.gnomish.app.take.TerminalWriteRetry;
import com.github.oinsio.gnomish.domain.engine.TaskOutcome;
import com.github.oinsio.gnomish.status.StatusLawReading;
import com.github.oinsio.gnomish.status.TrackerReport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Closes the gap {@link TakeOutcomeMapper} deliberately leaves open for a fresh {@code Completed}
 * outcome (task 5.11, design D11): {@link TakeOutcomeMapper#map} produces a placeholder
 * ("Task completed.") summary and never calls the tracker — this class renders the real,
 * operator-facing final report ({@link TrackerReport}, over the existing status model: no new
 * aggregation model, design D11) and performs the actual {@link Tracker#finish(TaskRef, String)} call, so a
 * take run ends identically with or without a TTY, mirroring how {@link TakeEscalationExit} closes
 * the equivalent gap for {@code Escalated} (task 5.8).
 *
 * <p>The report is {@link TrackerReport}'s finish text: the task's head block (task id/title,
 * stage, decisions, last decision), the task's usage as {@code gnomish usage --markdown} renders it
 * from the recorded rounds (design D8 of fix-untruthful-operator-reports), the rounds the task
 * branch records, stage by stage (FR24, design D5 as amended 2026-12-05 of harden-verification-integrity), and one appended
 * line naming the task branch (D11). The rounds are read through {@link RecordedRoundsRead}, a field
 * of this exit: never from the completed state, whose round list the engine emptied at the
 * pipeline's end ({@code TaskState.completed}), so a fresh finish and a recovered one ({@link
 * TakeReconcileFinish}) read the same history through the same parse and post the same text.
 *
 * <p>Scope note: only the {@code Completed} case is closed here. {@code Escalated} → {@code park}
 * was already closed by {@link TakeEscalationExit} (task 5.8); {@code Paused} → {@code
 * park(CHECKPOINT)} is closed by {@link TakePauseExit}.
 *
 * <p>A task that took transitions shows them in the head block, against the law of this run (design
 * D21 of add-signal-transitions).
 *
 * <p>Implements FR18, D11 of add-tracker-port; FR24 of harden-verification-integrity; FR16 of
 * add-signal-transitions.
 */
final class TakeFinishReport {

    private static final Logger log = LoggerFactory.getLogger(TakeFinishReport.class);

    private final RecordedRoundsRead rounds;

    /** @param rounds the read of the rounds the task branch records; never null */
    TakeFinishReport(RecordedRoundsRead rounds) {
        this.rounds = rounds;
    }

    /**
     * Renders the final report for {@code completed} and finishes the order's task on the tracker with
     * it (FR18, D11), then returns the matching {@link TakeResult.Delivered}.
     *
     * <p>The {@code tracker.finish} write is git-unfenced, so it is preceded by {@link
     * ClaimGuard#stillOurs} (FR7, design D6 of add-claim-heartbeat): when the claim was reaped or
     * taken over mid-run, the finish is skipped with a WARN rather than overwriting the new holder's
     * tracker state — the run still returns the mapped {@link TakeResult.Delivered} (the branch
     * carries the delivered outcome; the residual TOCTOU costs at most a stray label).
     *
     * <p>The git-unfenced {@code tracker.finish} write is wrapped in {@code retry} so a tracker
     * outage at the finish line is retried with backoff for the bounded hold-the-slot period (FR10,
     * D10, NFR-R3 of add-claim-heartbeat); on give-up the run still returns {@link
     * TakeResult.Delivered} and logs an ERROR naming the unreconciled finish, which
     * reconcile-on-resume completes later. The caller has already recorded the outcome commit and
     * owns the cleanup, so both branch-side steps are empty — a fresh write, which is what keeps it
     * from spending a probe read (FR10).
     *
     * <p>Implements FR18, D11 of add-tracker-port; FR7, FR10, D10, NFR-R3 of add-claim-heartbeat.
     *
     * @param completed the fresh engine completion to exit the run with, whose final context — every
     *     decision up to the end of this run, the run's own included — the report lists (D15 of
     *     add-decision-arbiter); never null
     * @param branchName the task branch's short name, appended as a report line; never null
     * @param order the take order whose task is finished: its tracker, the task's identity, and
     *     this instance's identity for the pre-write claim check; never null
     * @param retry the bounded terminal-write retry the finish runs under — the slot wiring's,
     *     built on the composition root's time source (FR18 of
     *     supervise-daemon-loops-and-embed-dashboard); never null
     * @return the {@link TakeResult.Delivered} the finish call was made with; never null
     */
    TakeResult finish(TaskOutcome.Completed completed, String branchName, TakeOrder order, TerminalWriteRetry retry) {
        return finish(completed, branchName, order, retry, new FinishTransition.Fresh(() -> {}, () -> {}));
    }

    /**
     * As the overload above, but with the completion's branch-side steps supplied: the {@code
     * Completed} outcome commit as the durable intent, and the cleanup commit plus workspace
     * disposal as the destructive tail behind the confirmed finish (FR9, FR10 of
     * harden-task-branch-contract). A recovered completion — a tip already recording {@code
     * Completed} — probes the tracker before re-driving the write.
     *
     * @param transition the completion's branch-side steps; never null
     */
    TakeResult finish(
            TaskOutcome.Completed completed,
            String branchName,
            TakeOrder order,
            TerminalWriteRetry retry,
            FinishTransition transition) {
        // Read before the transition's intent, the outcome commit: the last round's commit already
        // carries its record, so the rows are those a recovering pickup reads past that commit.
        var state = completed.finalState();
        var recorded = rounds.read(order.run().cloneDir(), order.taskId());
        String summary = TrackerReport.of(
                        completed.finalContext(),
                        state,
                        new StatusLawReading.OfRun(order.run().definition()),
                        recorded)
                .renderFinish("\nBranch: " + branchName);

        new FinishEffect(order, summary, retry, transition, log).drive();
        return new TakeResult.Delivered(completed.finalState(), summary);
    }
}
