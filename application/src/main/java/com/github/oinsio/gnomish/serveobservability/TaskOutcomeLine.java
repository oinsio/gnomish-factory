package com.github.oinsio.gnomish.serveobservability;

import com.github.oinsio.gnomish.app.port.tracker.ParkReason;
import java.time.Instant;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * A ledger {@code taskOutcome} line: written for every terminal slot result
 * that carries a final state — {@code delivered | awaitingHuman | aborted |
 * revoked} (design D6). {@code EmptyQueue}/{@code Skipped} results produce
 * no line at all (FR11) — there is no {@link TaskOutcomeLine} for them,
 * rather than one with an unmapped {@link TaskOutcome}.
 *
 * <p>{@code parkReason} carries {@link
 * com.github.oinsio.gnomish.app.take.TakeResult.AwaitingHuman#reason()}
 * verbatim when {@code outcome} is {@link TaskOutcome#AWAITING_HUMAN}, and
 * is null otherwise — reused directly rather than duplicated, since it is
 * exactly the data already available at the write point (design D6,
 * {@code TakeSlotRunner}, task group 4).
 *
 * <p>Each number is named by its scope (design D1 of fix-untruthful-operator-reports): {@code
 * stageAttempts} is the attempts used in {@code stage}, never the task's; {@code pickup…} is what
 * the pickup this line closes spent; {@code task…} is the whole task at that moment. The line
 * carries no {@code attemptsUsed} or {@code tokensByModel} (D5): a field that kept its name and
 * changed its meaning could not be told apart by a reader of both formats.
 *
 * <p>Inert value data compared by content.
 *
 * <p>Implements FR11 of add-serve-observability; FR6 of fix-untruthful-operator-reports.
 *
 * @param instance the writing process's identity; never null
 * @param taskId the tracker's original task id; never blank
 * @param outcome which terminal {@link com.github.oinsio.gnomish.app.take.TakeResult} variant
 *     produced this line; never null
 * @param parkReason why the task was parked; non-null iff {@code outcome} is
 *     {@link TaskOutcome#AWAITING_HUMAN}
 * @param stage the pipeline stage the task was in when it finished; null at
 *     pipeline end
 * @param stageAttempts attempts used in {@code stage}; never negative
 * @param startedAt when the run started; never null
 * @param finishedAt when the run finished; never null
 * @param wallMillis wall-clock duration of the run, in milliseconds; never negative
 * @param pickupRounds the rounds the pickup recorded; never negative, never above {@code taskRounds}
 * @param pickupTokensByModel the pickup's token usage keyed by resolved model id; possibly empty
 * @param taskRounds the rounds the task has recorded at the result; never negative
 * @param taskTokensByModel the task's token usage keyed by resolved model id; possibly empty
 */
public record TaskOutcomeLine(
        InstanceInfo instance,
        String taskId,
        TaskOutcome outcome,
        @Nullable ParkReason parkReason,
        @Nullable String stage,
        int stageAttempts,
        Instant startedAt,
        Instant finishedAt,
        long wallMillis,
        int pickupRounds,
        Map<String, LedgerTokenUsage> pickupTokensByModel,
        int taskRounds,
        Map<String, LedgerTokenUsage> taskTokensByModel)
        implements LedgerLine {

    public TaskOutcomeLine {
        if (taskId.isBlank()) {
            throw new IllegalArgumentException("TaskOutcomeLine.taskId must not be blank");
        }
        if ((outcome == TaskOutcome.AWAITING_HUMAN) != (parkReason != null)) {
            throw new IllegalArgumentException("TaskOutcomeLine.parkReason must be set iff outcome is AWAITING_HUMAN");
        }
        if (stageAttempts < 0) {
            throw new IllegalArgumentException("TaskOutcomeLine.stageAttempts must not be negative");
        }
        if (wallMillis < 0) {
            throw new IllegalArgumentException("TaskOutcomeLine.wallMillis must not be negative");
        }
        if (pickupRounds < 0) {
            throw new IllegalArgumentException("TaskOutcomeLine.pickupRounds must not be negative");
        }
        if (pickupRounds > taskRounds) {
            throw new IllegalArgumentException("TaskOutcomeLine.pickupRounds must not exceed taskRounds");
        }
        pickupTokensByModel = Map.copyOf(pickupTokensByModel);
        taskTokensByModel = Map.copyOf(taskTokensByModel);
    }
}
