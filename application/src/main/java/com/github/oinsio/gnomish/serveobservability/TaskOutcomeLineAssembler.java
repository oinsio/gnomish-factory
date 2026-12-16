package com.github.oinsio.gnomish.serveobservability;

import com.github.oinsio.gnomish.app.port.tracker.ParkReason;
import com.github.oinsio.gnomish.app.take.TakeResult;
import com.github.oinsio.gnomish.app.take.TaskSummaryAssembler;
import com.github.oinsio.gnomish.domain.engine.TokenUsage;
import com.github.oinsio.gnomish.domain.engine.UsageFold;
import com.github.oinsio.gnomish.status.TaskSummary;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The pure mapping from a terminal {@link TakeResult} to the ledger's {@code taskOutcome} line
 * (design D6, FR11): only the four variants carrying a {@code finalState} —
 * {@link TakeResult.Delivered}, {@link TakeResult.AwaitingHuman}, {@link TakeResult.Aborted},
 * {@link TakeResult.Revoked} — map to a {@link TaskOutcomeLine}; {@link TakeResult.EmptyQueue},
 * {@link TakeResult.Skipped}, {@link TakeResult.InfrastructureUnavailable}, {@link
 * TakeResult.OperatorPreconditionUnmet} and {@link TakeResult.ProviderHeld} map to {@code null}
 * since no engine run happened, or the one that did recorded nothing, so no line is written for
 * them ("engine run happened iff spend happened iff line exists", design D6; the last three added
 * by design D9 of `add-base-ref-resolution`, D18 of `add-sandbox-base-image` and D4 of
 * `add-subscription-limit-gate`, NG10: a provider hold writes no ledger line).
 *
 * <p>{@code stage}, {@code stageAttempts} and the four usage figures are not derived here: they
 * come from the {@link TaskSummary} {@link TaskSummaryAssembler} builds, the one extraction of a
 * terminal result's facts, which the log plane's canonical task summary is also rendered from (FR3,
 * design D3 of harden-logging-observability; D4 of fix-untruthful-operator-reports). The line reads
 * no {@code finalState} of its own: the pickup's rounds and tokens are the summary's {@code
 * pickupUsage()} (the fold's {@code since}, D2), the task's are its {@code taskUsage()}, each
 * converted field-for-field from {@link TokenUsage} to this package's {@link LedgerTokenUsage}
 * (mirroring {@link LedgerTokenUsage}'s own package-local-copy rationale). Sharing the summary is
 * what keeps the ledger line and the summary line from ever disagreeing about the same pickup.
 *
 * <p>The {@code parkReason} stays this assembler's own read of the result: the ledger records it
 * as the {@link ParkReason} enum the tracker port owns, while the summary — a deliberately neutral
 * value — carries only its name.
 *
 * <p>Stateless: a pure function with no fields, following the module's assembler convention
 * (e.g. {@link TrackerHealthAssembler}, {@link SlotEntryAssembler}). The summary assembler is the
 * caller's, so the line reads the same pickup holder as the result's log line (design D3 of
 * fix-untruthful-operator-reports).
 *
 * <p>Implements FR11, D6 of add-serve-observability; FR5, FR6, FR16 of fix-untruthful-operator-reports.
 */
public final class TaskOutcomeLineAssembler {

    private TaskOutcomeLineAssembler() {}

    /**
     * Assembles a {@link TaskOutcomeLine} for {@code result}, or returns {@code null} for the
     * variants with no {@code finalState} to derive a line from — {@code EmptyQueue}, {@code Skipped},
     * {@code InfrastructureUnavailable}, {@code OperatorPreconditionUnmet} and {@code ProviderHeld} (the ones {@link
     * TaskSummaryAssembler} summarizes to {@code null}).
     *
     * @param summaries the slot wiring's summary assembler, which reads the pickup holder without
     *     consuming it; never null
     * @param instance the writing process's identity; never null
     * @param taskId the tracker's original task id; never blank
     * @param result the slot's terminal result; never null
     * @param startedAt when the run started; never null
     * @param finishedAt when the run finished; never null (must not precede {@code startedAt})
     * @return the assembled line, or {@code null} for a result without an engine run
     */
    public static @Nullable TaskOutcomeLine assemble(
            TaskSummaryAssembler summaries,
            InstanceInfo instance,
            String taskId,
            TakeResult result,
            Instant startedAt,
            Instant finishedAt) {
        Duration wall = Duration.between(startedAt, finishedAt);
        TaskSummary summary = summaries.assemble(taskId, result, wall);
        if (summary == null) {
            return null;
        }
        return lineOf(instance, taskId, summary, parkReasonOf(result), startedAt, finishedAt);
    }

    /**
     * Assembles the line of a slot that ended with no result (design D20, FR18 of
     * add-sandbox-base-image): the summary of a result with no state ({@link
     * TaskSummary#withoutState}, D14 of fix-untruthful-operator-reports), so the line claims the
     * outcome {@code aborted} and the wall time only — no stage, no attempts, zero rounds and no
     * tokens for the pickup and the task.
     *
     * @param instance the writing process's identity; never null
     * @param taskId the tracker's original task id; never blank
     * @param startedAt when the slot started; never null
     * @param finishedAt when the slot ended; never null (must not precede {@code startedAt})
     * @return the assembled line; never null
     */
    public static TaskOutcomeLine crashed(InstanceInfo instance, String taskId, Instant startedAt, Instant finishedAt) {
        TaskSummary summary =
                TaskSummary.withoutState(TaskSummary.Outcome.ABORTED, null, Duration.between(startedAt, finishedAt));
        return lineOf(instance, taskId, summary, null, startedAt, finishedAt);
    }

    /** The one construction of a line: every figure from the summary (D4, D11 row 2). */
    private static TaskOutcomeLine lineOf(
            InstanceInfo instance,
            String taskId,
            TaskSummary summary,
            @Nullable ParkReason parkReason,
            Instant startedAt,
            Instant finishedAt) {
        return new TaskOutcomeLine(
                instance,
                taskId,
                outcomeOf(summary.outcome()),
                parkReason,
                summary.stage(),
                summary.stageAttempts(),
                startedAt,
                finishedAt,
                summary.wall().toMillis(),
                summary.pickupUsage().rounds(),
                toLedgerTokens(UsageFold.byModel(summary.pickupUsage())),
                summary.taskUsage().rounds(),
                toLedgerTokens(UsageFold.byModel(summary.taskUsage())));
    }

    /**
     * The ledger's own outcome vocabulary for the summary's — two enums naming the same four
     * families in two planes, exhaustively mapped so a family added to one fails to compile until
     * it is added to the other.
     */
    private static TaskOutcome outcomeOf(TaskSummary.Outcome outcome) {
        return switch (outcome) {
            case DELIVERED -> TaskOutcome.DELIVERED;
            case AWAITING_HUMAN -> TaskOutcome.AWAITING_HUMAN;
            case ABORTED -> TaskOutcome.ABORTED;
            case REVOKED -> TaskOutcome.REVOKED;
        };
    }

    /**
     * The park reason as the typed enum the ledger records, read straight off the result — the one
     * fact the neutral summary carries only by name (see the class javadoc).
     */
    private static @Nullable ParkReason parkReasonOf(TakeResult result) {
        return result instanceof TakeResult.AwaitingHuman awaitingHuman ? awaitingHuman.reason() : null;
    }

    private static Map<String, LedgerTokenUsage> toLedgerTokens(Map<String, TokenUsage> tokensByModel) {
        Map<String, LedgerTokenUsage> mapped = new LinkedHashMap<>();
        tokensByModel.forEach((model, usage) -> mapped.put(model, LedgerTokenUsage.of(usage)));
        return mapped;
    }
}
