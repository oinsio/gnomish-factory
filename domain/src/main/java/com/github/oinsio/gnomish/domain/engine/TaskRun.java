package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * The task run: everything a task's branch records about its progress, changed together (the
 * aggregate of design D17 of model-task-run-aggregate; glossary "Task run"). The facts of a task's
 * birth (base commit, creation time, base pin) never change and stay in the adapter's document.
 *
 * <p>{@link #handle} is the one entry for lifecycle events: a pure function of the run and the
 * command that answers what the event changes, so no caller and no writer chooses a visit-opening
 * transition or a rule of the outcome itself. The return of a task follows design D8's table:
 *
 * <ul>
 *   <li>an escalation returned with a reply records the decision in a visit opened {@code decided}
 *       (row 9), for every kind;
 *   <li>an escalation returned with no reply resumes in a visit opened {@code resumed} (row 10),
 *       unless it is a question, which is {@link RunChange.StillAsked} (row 15);
 *   <li>an abort, or a pause recorded at a position that is no gate, returned with no reply
 *       continues from the state as recorded (row 14); a reply on either is refused;
 *   <li>a pause at its gate, a completion, or no outcome refuses both returns.
 * </ul>
 *
 * <p>A return, an arbiter's decision and an approval clear the outcome and the mark and carry the
 * last escalation. An {@code End} records its outcome, replaces the last escalation with an
 * escalated outcome's report and carries it otherwise, and owes the mark when a tracker write
 * follows and the outcome is no abort, whose tracker write is best-effort. An {@code End} the run
 * already records is {@link RunChange.Unchanged}.
 *
 * <p>A plain final class rather than a record, compared by its five values: PIT cannot redefine a
 * record's bytecode in an already-loaded class, so mutations of the rules above came back
 * RUN_ERROR and dropped them out of the mutation gate (hcoles/pitest#1285; the precedent is {@code
 * EgressRefusal}). The accessors keep a record's names.
 *
 * <p>Implements FR9, FR14, G5 of model-task-run-aggregate.
 */
public final class TaskRun {

    private final TaskContext context;
    private final TaskState state;
    private final @Nullable RecordedOutcome outcome;
    private final @Nullable EscalationReport lastEscalation;
    private final boolean trackerWriteOwed;

    /**
     * @param context the task context with its decisions; never null
     * @param state the progress: position, current visit, counters, round list; never null
     * @param outcome the recorded outcome, or {@code null} while a visit is in progress
     * @param lastEscalation the last escalation report recorded, or {@code null} when none was
     * @param trackerWriteOwed whether the recorded outcome owes a tracker write not yet confirmed
     */
    public TaskRun(
            TaskContext context,
            TaskState state,
            @Nullable RecordedOutcome outcome,
            @Nullable EscalationReport lastEscalation,
            boolean trackerWriteOwed) {
        this.context = context;
        this.state = state;
        this.outcome = outcome;
        this.lastEscalation = lastEscalation;
        this.trackerWriteOwed = trackerWriteOwed;
    }

    /** The task context with its decisions; never null. */
    public TaskContext context() {
        return context;
    }

    /** The progress: position, current visit, counters, round list; never null. */
    public TaskState state() {
        return state;
    }

    /** The recorded outcome, or {@code null} while a visit is in progress. */
    public @Nullable RecordedOutcome outcome() {
        return outcome;
    }

    /** The last escalation report recorded, or {@code null} when none was. */
    public @Nullable EscalationReport lastEscalation() {
        return lastEscalation;
    }

    /** Whether the recorded outcome owes a tracker write not yet confirmed. */
    public boolean trackerWriteOwed() {
        return trackerWriteOwed;
    }

    /**
     * Where this run stands (design D19 of model-task-run-aggregate): {@link RunState.AwaitingApproval}
     * at a gate, whatever the outcome; otherwise the recorded outcome decides, a pause at a position
     * that is no gate reading as {@link RunState.Parked}; with no outcome, {@link
     * RunState.InProgress} when any round is recorded, {@link RunState.Answered} when none is and a
     * decision opened the visit, and {@link RunState.Created} otherwise.
     *
     * <p>Asked of the state as recorded, before {@link TaskState#startOfStage} filters it: a run that
     * just advanced or was just approved holds the closed visit's rounds and reads {@code InProgress}
     * (NFR-R1, NFR-O1). The decision and resume transitions empty the round list, so "no round
     * recorded" and "no round of the current visit" are one fact where {@code Answered} is judged.
     *
     * <p>Implements FR15, FR16, G8 of model-task-run-aggregate.
     *
     * @return the run state; never null
     */
    public RunState runState() {
        if (state.position() instanceof Position.AwaitingApproval) {
            return new RunState.AwaitingApproval();
        }
        return switch (outcome) {
            case null -> resumable();
            case RecordedOutcome.Completed ignored -> new RunState.CompletedUncleaned();
            case RecordedOutcome.Aborted ignored -> new RunState.Aborted();
            case RecordedOutcome.Paused ignored -> new RunState.Parked();
            case RecordedOutcome.Escalated ignored -> new RunState.Parked();
        };
    }

    /** The run state with no outcome recorded: the round list and the visit's opening decide. */
    private RunState resumable() {
        if (!state.attempts().isEmpty()) {
            return new RunState.InProgress();
        }
        return state.visit().opening() == VisitOpening.DECIDED ? new RunState.Answered() : new RunState.Created();
    }

    /**
     * What {@code command} changes in this run. Pure: this run is not changed, and an answer other
     * than {@link RunChange.Applied} names no new run.
     *
     * @param command the lifecycle event; never null
     * @return the one answer; never null
     */
    public RunChange handle(RunCommand command) {
        return switch (command) {
            case RunCommand.ReturnWithReply(var decision) -> returnWithReply(decision);
            case RunCommand.ReturnWithoutReply() -> returnWithoutReply();
            case RunCommand.ArbiterDecided(var decision) -> arbiterDecided(decision);
            case RunCommand.Approve(var gate, var definition) -> approve(gate, definition);
            case RunCommand.End(var ended, var trackerWrite) -> end(ended, trackerWrite);
        };
    }

    /**
     * Whether a bare return of an escalation of this kind leaves its question open: true for a
     * question alone. The one test of a question (design D8, D12 of model-task-run-aggregate); the
     * park comment reads it to choose its sentence (D16).
     *
     * @param report the escalation; never null
     * @return {@code true} only for {@link EscalationReport.DecisionNeeded}
     */
    public static boolean replyRequired(EscalationReport report) {
        return question(report) != null;
    }

    /** The question {@code report} asks, or {@code null}: the switch behind {@link #replyRequired}. */
    private static EscalationReport.@Nullable DecisionNeeded question(EscalationReport report) {
        return switch (report) {
            case EscalationReport.DecisionNeeded asked -> asked;
            case EscalationReport.AttemptsExhausted ignored -> null;
            case EscalationReport.CannotVerify ignored -> null;
            case EscalationReport.PipelineMismatch ignored -> null;
            case EscalationReport.CannotExecute ignored -> null;
            case EscalationReport.BudgetExhausted ignored -> null;
        };
    }

    // A gate asks no question, so a reply is refused there before the outcome is read: the
    // escalation a gate may carry answers nothing either (the state table's note of 2026-12-19).
    private RunChange returnWithReply(Decision decision) {
        if (state.position() instanceof Position.AwaitingApproval) {
            return new RunChange.Refused(RunRefusal.REPLY_AT_GATE);
        }
        return switch (outcome) {
            case null -> new RunChange.Refused(RunRefusal.NO_OUTCOME);
            case RecordedOutcome.Escalated ignored -> cleared(context.withDecision(decision), state.decided());
            case RecordedOutcome.Aborted ignored -> new RunChange.Refused(RunRefusal.NOT_AN_ESCALATION);
            case RecordedOutcome.Paused ignored -> new RunChange.Refused(RunRefusal.NOT_AN_ESCALATION);
            case RecordedOutcome.Completed ignored -> new RunChange.Refused(RunRefusal.NOT_AN_ESCALATION);
        };
    }

    private RunChange returnWithoutReply() {
        return switch (outcome) {
            case null -> new RunChange.Refused(RunRefusal.NO_OUTCOME);
            case RecordedOutcome.Escalated(var report) -> resumedOrAsked(report);
            case RecordedOutcome.Aborted ignored -> cleared(context, state);
            case RecordedOutcome.Paused ignored ->
                state.position() instanceof Position.AwaitingApproval
                        ? new RunChange.Refused(RunRefusal.NOT_AN_ESCALATION)
                        : cleared(context, state);
            case RecordedOutcome.Completed ignored -> new RunChange.Refused(RunRefusal.NOT_AN_ESCALATION);
        };
    }

    private RunChange resumedOrAsked(EscalationReport report) {
        var asked = question(report);
        return asked != null ? new RunChange.StillAsked(asked) : cleared(context, state.resumed());
    }

    private RunChange arbiterDecided(Decision decision) {
        if (outcome != null) {
            return new RunChange.Refused(RunRefusal.OUTCOME_RECORDED);
        }
        return cleared(context.withDecision(decision), state.decided());
    }

    private RunChange approve(Position.AwaitingApproval gate, PipelineDefinition definition) {
        if (!state.position().equals(gate)) {
            return new RunChange.Refused(RunRefusal.NOT_AT_GATE);
        }
        return cleared(context, state.approved(definition));
    }

    private RunChange end(RecordedOutcome ended, TrackerWrite trackerWrite) {
        var last = ended instanceof RecordedOutcome.Escalated(var report) ? report : lastEscalation;
        var owed = trackerWrite == TrackerWrite.OWED && !(ended instanceof RecordedOutcome.Aborted);
        var next = new TaskRun(context, state, ended, last, owed);
        return next.equals(this) ? new RunChange.Unchanged(this) : new RunChange.Applied(next);
    }

    /** An applied event that consumes the outcome: outcome and mark cleared, last escalation carried. */
    private RunChange cleared(TaskContext nextContext, TaskState nextState) {
        return new RunChange.Applied(new TaskRun(nextContext, nextState, null, lastEscalation, false));
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof TaskRun that
                && context.equals(that.context)
                && state.equals(that.state)
                && Objects.equals(outcome, that.outcome)
                && Objects.equals(lastEscalation, that.lastEscalation)
                && trackerWriteOwed == that.trackerWriteOwed;
    }

    @Override
    public int hashCode() {
        return Objects.hash(context, state, outcome, lastEscalation, trackerWriteOwed);
    }

    @Override
    public String toString() {
        return "TaskRun[context=" + context + ", state=" + state + ", outcome=" + outcome + ", lastEscalation="
                + lastEscalation + ", trackerWriteOwed=" + trackerWriteOwed + "]";
    }
}
