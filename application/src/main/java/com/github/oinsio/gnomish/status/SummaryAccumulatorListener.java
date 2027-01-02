package com.github.oinsio.gnomish.status;

import com.github.oinsio.gnomish.domain.engine.EngineEvent;
import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.domain.engine.TaskOutcome;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.domain.engine.port.EngineEventListener;
import java.time.Duration;
import org.jspecify.annotations.Nullable;

/**
 * The manual-run end of the canonical task summary (design D3, FR3 of
 * harden-logging-observability): an {@link EngineEventListener} that times the run from {@link
 * EngineEvent.RunStarted} and emits the one summary line on {@link EngineEvent.TaskFinished}.
 *
 * <p>A manual run has no terminal {@code TakeResult} to map — it has no claim, no slot and no
 * tracker write, and it ends by returning or by throwing, differently per mode (in-place, git,
 * container, resume). What it does have is the engine's own run bookend, which fires for every
 * terminal outcome including pre-flight escalations that never reached a stage. So the bookend is
 * the assembly point: one listener covers all five manual entry points without any of them
 * learning about the log plane.
 *
 * <p>What it accumulates is only the wall time. The stage, the stage's attempts and the usage are
 * derived from the outcome's {@code finalState} by {@link TaskSummary#of}, the one construction of
 * the facts — summing the event stream's per-round usage in parallel would be a second accounting
 * of the same numbers, and a second accounting is exactly how two planes come to disagree. The
 * pickup's baseline is read from the process's one {@link PickupHolder}, which joins the same
 * listener composite ahead of this one and whose entry {@code ManualRunDrive} clears at the run's
 * start (design D3 of fix-untruthful-operator-reports); the escalation report is the outcome's own.
 *
 * <p>Kept in sync with {@link com.github.oinsio.gnomish.app.take.TaskSummaryAssembler}: both map
 * their terminal source onto the four {@link TaskSummary.Outcome} families and their park reasons
 * the same way, so the same task described by a manual run and by a serve slot reads the same. The
 * facts are derived once, by {@link TaskSummary#of} (design D4, D10 of
 * fix-untruthful-operator-reports); what stays a pair is only this mapping. {@link
 * TaskSummary.Outcome#REVOKED} is the one family this end cannot produce and the other end can — a
 * manual run holds no claim, so nothing can revoke it (design D8 of harden-logging-observability).
 *
 * <p>Wall time comes from {@link System#nanoTime()}: a duration must not be affected by a
 * wall-clock adjustment landing mid-run, and the same monotonic source is what the serve/take end
 * measures with.
 *
 * <p>Every branch here is a plain arithmetic or logging step with no I/O of its own, so — like
 * {@link LoggingEventListener} — this class needs no defensive exception handling to satisfy the
 * port's "never throw past {@code onEvent}" contract.
 *
 * <p>Implements FR3 of harden-logging-observability; FR4, FR8 of fix-untruthful-operator-reports.
 */
public final class SummaryAccumulatorListener implements EngineEventListener {

    /**
     * The run's start reading, rewritten on {@link EngineEvent.RunStarted} and read on {@link
     * EngineEvent.TaskFinished}.
     *
     * <p>{@code volatile} because the two events need not reach this listener on the same thread:
     * the engine runs stage work on virtual threads, and a plain field written by one and read by
     * another is a data race whose visible symptom would be a summary reporting the construction
     * time instead of the run — a wrong duration on the line, not a crash, so nothing would fail
     * loudly. One listener instance serves exactly one manual run ({@code ManualRunRunner}), so
     * the field carries no cross-run state that a lock would have to guard.
     */
    private volatile long startedNanos = System.nanoTime();

    private final PickupHolder pickups;

    /**
     * @param pickups the process's one pickup holder, a member of the same listener composite, so
     *     it has seen the run's first {@code RunStarted} when the summary is assembled; never null
     */
    public SummaryAccumulatorListener(PickupHolder pickups) {
        this.pickups = pickups;
    }

    /**
     * Starts the clock on the run bookend and emits the summary on the closing one; every other
     * event is not this listener's business.
     *
     * @param event the event that just occurred; never null
     */
    @Override
    public void onEvent(EngineEvent event) {
        switch (event) {
            case EngineEvent.RunStarted _ -> startedNanos = System.nanoTime();
            case EngineEvent.TaskFinished finished ->
                AnchorLog.taskSummary(summaryOf(finished.taskId(), finished.outcome()));
            case EngineEvent.AttemptStarted _,
                    EngineEvent.ExecutionFinished _,
                    EngineEvent.CheckStarted _,
                    EngineEvent.PendingPolled _,
                    EngineEvent.PendingTimedOut _,
                    EngineEvent.CheckFinished _,
                    EngineEvent.AttemptFinished _,
                    EngineEvent.ArbiterConsulted _,
                    EngineEvent.TransitionTaken _,
                    EngineEvent.TransitionRefused _ -> {}
        }
    }

    /**
     * Maps the engine's terminal outcome onto the summary vocabulary. A pause and an escalation
     * are both parks awaiting a human, distinguished by the same reason names the tracker port
     * uses on the other end, so the two assemblers word an identical situation identically.
     */
    private TaskSummary summaryOf(String taskId, TaskOutcome outcome) {
        Duration wall = WallTime.since(startedNanos);
        return switch (outcome) {
            case TaskOutcome.Completed completed ->
                summary(taskId, TaskSummary.Outcome.DELIVERED, null, null, completed.finalState(), wall);
            case TaskOutcome.Paused paused ->
                summary(taskId, TaskSummary.Outcome.AWAITING_HUMAN, "CHECKPOINT", null, paused.finalState(), wall);
            case TaskOutcome.Escalated escalated ->
                summary(
                        taskId,
                        TaskSummary.Outcome.AWAITING_HUMAN,
                        "ESCALATION",
                        escalated.report(),
                        escalated.finalState(),
                        wall);
            case TaskOutcome.Aborted aborted ->
                summary(taskId, TaskSummary.Outcome.ABORTED, null, null, aborted.finalState(), wall);
        };
    }

    /**
     * The summary through the one factory (D4 of fix-untruthful-operator-reports), with the
     * pickup's baseline read from the holder (D3); the escalation report is the engine outcome's
     * own.
     */
    private TaskSummary summary(
            String taskId,
            TaskSummary.Outcome outcome,
            @Nullable String parkReason,
            @Nullable EscalationReport escalation,
            TaskState finalState,
            Duration wall) {
        return TaskSummary.of(
                outcome, parkReason, escalation, finalState, pickups.baseline(taskId, finalState.totals()), wall);
    }
}
