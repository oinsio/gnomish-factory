package com.github.oinsio.gnomish.app.take;

import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.status.PickupHolder;
import com.github.oinsio.gnomish.status.TaskSummary;
import java.time.Duration;
import org.jspecify.annotations.Nullable;

/**
 * The serve/take end of the canonical task summary (design D3, FR3 of
 * harden-logging-observability): the pure mapping from a terminal {@link TakeResult} to the facts
 * {@code AnchorLog.taskSummary} renders.
 *
 * <p>Only the four variants carrying a {@code finalState} map to a summary; an {@link
 * TakeResult.Aborted} or {@link TakeResult.AwaitingHuman} whose state is null maps to {@link
 * TaskSummary#withoutState} (design D14 of fix-untruthful-operator-reports). {@link
 * TakeResult.EmptyQueue}, {@link TakeResult.Skipped}, {@link TakeResult.InfrastructureUnavailable}
 * and {@link TakeResult.OperatorPreconditionUnmet} map to {@code null} — no engine run happened, so there is no task to summarize, the same boundary
 * {@code TaskOutcomeLineAssembler} draws for the ledger. {@link TakeResult.ProviderHeld} maps to
 * {@code null} too: the round that met the hold was not recorded, so there is nothing of the task's
 * to summarize, and {@code SummaryAccumulatorListener}, which carries no {@link TakeResult}, needs no
 * mirrored arm (design D4 of add-subscription-limit-gate).
 *
 * <p>This is deliberately the <em>shared</em> fact extraction rather than a second one:
 * {@code serveobservability.TaskOutcomeLineAssembler} builds the ledger's {@code taskOutcome}
 * line from the summary this returns, so the log plane and the machine plane cannot come to
 * disagree about a task's stage, attempts or token totals (the spec's "the same summary facts
 * that feed the ledger where a ledger line exists").
 *
 * <p>Kept in sync with {@link com.github.oinsio.gnomish.status.SummaryAccumulatorListener}: both
 * map their terminal source onto the four {@link TaskSummary.Outcome} families and their park
 * reasons the same way, so a manual run and a serve slot name an identical situation identically.
 * The facts themselves are derived once, by {@link TaskSummary#of} (design D4, D10 of
 * fix-untruthful-operator-reports); what stays a pair is only this mapping, because the sources
 * differ — a terminal result here, an engine outcome there (design D8 of
 * harden-logging-observability).
 *
 * <p>A result carries the final state only, so the two facts only the engine's events know — the
 * pickup's baseline and the escalation report it ended with — are read from the process's one
 * {@link PickupHolder} by the task's id (design D3, D7 of fix-untruthful-operator-reports). The
 * read does not consume: the log line and the ledger line of one {@code serve} result are
 * assembled separately, each through this class, and read the same facts.
 *
 * <p>Holds the holder as its one field; otherwise a pure mapping.
 *
 * <p>Implements FR3, D3 of harden-logging-observability; FR14 of add-subscription-limit-gate; FR4,
 * FR5, FR8 of fix-untruthful-operator-reports.
 */
public final class TaskSummaryAssembler {

    private final PickupHolder pickups;

    /**
     * @param pickups the process's one holder of each pickup's baseline and escalation report, the
     *     same instance every engine run of the invocation fans its events into; never null
     */
    public TaskSummaryAssembler(PickupHolder pickups) {
        this.pickups = pickups;
    }

    /**
     * Assembles the summary facts for {@code result}, or returns {@code null} for the variants
     * that describe a run that never happened.
     *
     * @param taskId the id of the task the result is of, equal to the engine's task id; never null
     * @param result the terminal result of a claimed-and-worked task; never null
     * @param wall how long the work took; never negative
     * @return the summary facts, or {@code null} for {@code EmptyQueue}/{@code Skipped}/{@code
     *     InfrastructureUnavailable}/{@code OperatorPreconditionUnmet}/{@code ProviderHeld}
     */
    public @Nullable TaskSummary assemble(String taskId, TakeResult result, Duration wall) {
        return switch (result) {
            case TakeResult.Delivered delivered ->
                summary(taskId, TaskSummary.Outcome.DELIVERED, null, delivered.finalState(), wall);
            case TakeResult.AwaitingHuman awaitingHuman ->
                summary(
                        taskId,
                        TaskSummary.Outcome.AWAITING_HUMAN,
                        awaitingHuman.reason().name(),
                        awaitingHuman.finalState(),
                        wall);
            case TakeResult.Aborted aborted ->
                summary(taskId, TaskSummary.Outcome.ABORTED, null, aborted.finalState(), wall);
            case TakeResult.Revoked revoked ->
                summary(taskId, TaskSummary.Outcome.REVOKED, null, revoked.finalState(), wall);
            case TakeResult.EmptyQueue ignored -> null;
            case TakeResult.Skipped ignored -> null;
            case TakeResult.InfrastructureUnavailable ignored -> null;
            case TakeResult.OperatorPreconditionUnmet ignored -> null;
            case TakeResult.ProviderHeld ignored -> null;
        };
    }

    /**
     * The summary of a result, through the one factory (D4 of fix-untruthful-operator-reports), with
     * the pickup's baseline and escalation report read from the holder (D3, D7): a task the holder
     * has no entry for had no engine run in this pickup. A failure arm's result that carries no
     * state — its read of the recorded state found none, or failed — claims the outcome and the wall
     * time only (D14).
     */
    private TaskSummary summary(
            String taskId,
            TaskSummary.Outcome outcome,
            @Nullable String parkReason,
            @Nullable TaskState finalState,
            Duration wall) {
        if (finalState == null) {
            return TaskSummary.withoutState(outcome, parkReason, wall);
        }
        return TaskSummary.of(
                outcome,
                parkReason,
                pickups.escalation(taskId).orElse(null),
                finalState,
                pickups.baseline(taskId, finalState.totals()),
                wall);
    }
}
