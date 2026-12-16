package com.github.oinsio.gnomish.status;

import com.github.oinsio.gnomish.domain.engine.EscalationKind;
import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.domain.engine.Position;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.domain.engine.UsageFold;
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot;
import java.time.Duration;
import org.jspecify.annotations.Nullable;

/**
 * The canonical task summary's facts (design D3, FR3 of harden-logging-observability): the one
 * value {@link AnchorLog#taskSummary} renders, whichever mode produced it.
 *
 * <p>One construction of the facts (design D4 of fix-untruthful-operator-reports): {@link #of}
 * derives the stage, the stage's attempts, the pickup's usage ({@code UsageFold.since}, D2), the
 * task's usage and the escalation kind's word ({@link EscalationKind#word}) from the final state;
 * a result with no state calls {@link #withoutState} (D14). The constructors are private, so no
 * caller hands the summary a figure of its own. Each number is named by its scope (D1). Neutral of
 * its sources (no {@code TakeResult} or ledger record); not the drain run's {@code RunSummaryLine}.
 *
 * <p>Implements FR3 of harden-logging-observability; FR4, FR5, FR8 of fix-untruthful-operator-reports.
 */
public final class TaskSummary {

    private final Outcome outcome;
    private final @Nullable String parkReason;
    private final @Nullable String escalationKind;
    private final boolean fromState;
    private final @Nullable String stage;
    private final int stageAttempts;
    private final Duration wall;
    private final UsageSnapshot pickupUsage;
    private final UsageSnapshot taskUsage;

    /** Derives every fact once from a final state, the pickup's usage through {@link UsageFold#since} (D2). */
    private TaskSummary(
            Outcome outcome,
            @Nullable String parkReason,
            @Nullable EscalationReport escalation,
            TaskState finalState,
            PickupBaseline baseline,
            Duration wall) {
        this.outcome = outcome;
        this.parkReason = parkReason;
        this.escalationKind = escalation == null ? null : EscalationKind.word(escalation);
        this.fromState = true;
        this.stage = stageOf(finalState.position());
        this.stageAttempts = finalState.attemptsUsed();
        this.wall = nonNegative(wall);
        this.taskUsage = finalState.totals();
        this.pickupUsage = UsageFold.since(baseline.totals(), taskUsage);
    }

    /** The facts of a result with no state (D14): no stage, no attempts, zero usage, no {@code since}. */
    private TaskSummary(Outcome outcome, @Nullable String parkReason, Duration wall) {
        this.outcome = outcome;
        this.parkReason = parkReason;
        this.escalationKind = null;
        this.fromState = false;
        this.stage = null;
        this.stageAttempts = 0;
        this.wall = nonNegative(wall);
        this.taskUsage = UsageSnapshot.EMPTY;
        this.pickupUsage = UsageSnapshot.EMPTY;
    }

    private static Duration nonNegative(Duration wall) {
        if (wall.isNegative()) {
            throw new IllegalArgumentException("TaskSummary.wall must not be negative");
        }
        return wall;
    }

    /**
     * The summary of a pickup that reached a terminal result with a final state (D4).
     *
     * @param parkReason why the task was parked, with {@link Outcome#AWAITING_HUMAN}; null otherwise
     * @param escalation the engine's escalation report the pickup ended with; null when it ended
     *     otherwise, or parked outside the engine (D7)
     * @param baseline the task's totals the pickup's first engine run started from
     * @param wall wall-clock duration of the pickup's work; never negative
     */
    public static TaskSummary of(
            Outcome outcome,
            @Nullable String parkReason,
            @Nullable EscalationReport escalation,
            TaskState finalState,
            PickupBaseline baseline,
            Duration wall) {
        return new TaskSummary(outcome, parkReason, escalation, finalState, baseline, wall);
    }

    /**
     * The summary of a result that carries no state (D14): an unclassified slot crash, or a failure
     * arm whose read of the recorded state found none or failed. It claims the outcome, the park
     * reason and the wall time only: no stage, no attempts, zero rounds for the pickup and the task.
     */
    public static TaskSummary withoutState(Outcome outcome, @Nullable String parkReason, Duration wall) {
        return new TaskSummary(outcome, parkReason, wall);
    }

    private static @Nullable String stageOf(Position position) {
        return switch (position) {
            case Position.AtStage atStage -> atStage.name();
            // FR1 of make-checkpoint-gate-durable: a checkpoint names the gate — the stage that passed.
            case Position.AwaitingApproval gate -> gate.stage();
            case Position.PipelineEnd _ -> null;
        };
    }

    /** Returns which terminal family the task left the factory in; never null. */
    public Outcome outcome() {
        return outcome;
    }

    /** Returns why the task was parked, with {@link Outcome#AWAITING_HUMAN}; null otherwise. */
    public @Nullable String parkReason() {
        return parkReason;
    }

    /** Returns the escalation kind's word ({@link EscalationKind}), or null when none was raised. */
    public @Nullable String escalationKind() {
        return escalationKind;
    }

    /**
     * Returns whether the facts were derived from a final state; false for {@link #withoutState}, whose
     * null {@link #stage()} means "no stage known", not the pipeline's end.
     */
    public boolean fromState() {
        return fromState;
    }

    /** Returns the stage the task was in when it finished; null at pipeline end or without a state. */
    public @Nullable String stage() {
        return stage;
    }

    /** Returns the attempts used in {@link #stage()}, never the task's; never negative. */
    public int stageAttempts() {
        return stageAttempts;
    }

    /** Returns wall-clock duration of the pickup's work; never negative. */
    public Duration wall() {
        return wall;
    }

    /** Returns what the task's totals hold beyond the pickup's baseline (D2); never null. */
    public UsageSnapshot pickupUsage() {
        return pickupUsage;
    }

    /** Returns the task's totals at the result; never null. */
    public UsageSnapshot taskUsage() {
        return taskUsage;
    }

    /**
     * The terminal families a task can leave the factory in, and the reader reaction each one
     * warrants (ADR 0004's level policy): a delivery and a park are lifecycle anchors an operator
     * reads after the fact; an abort and a revocation are states an operator should look at.
     *
     * <p>The set mirrors the ledger's {@code taskOutcome} vocabulary, not the engine's: it includes
     * the outcomes that happen outside an engine run (a revoked claim, a quarantined branch).
     */
    public enum Outcome {
        /** The pipeline finished and the work was delivered. */
        DELIVERED("delivered", false),
        /** The task is parked for a human — escalation, checkpoint, or an infrastructure fix. */
        AWAITING_HUMAN("awaitingHuman", false),
        /** The run ended on an infrastructure abort. */
        ABORTED("aborted", true),
        /** The claim was lost or withdrawn while the run held it. */
        REVOKED("revoked", true);

        private final String word;
        private final boolean worthLookingAt;

        Outcome(String word, boolean worthLookingAt) {
            this.word = word;
            this.worthLookingAt = worthLookingAt;
        }

        /** The outcome as it is written in the summary line; never null. */
        public String word() {
            return word;
        }

        /** Whether the summary line is a WARN an operator should look at, not an INFO anchor (ADR 0004). */
        public boolean worthLookingAt() {
            return worthLookingAt;
        }
    }
}
