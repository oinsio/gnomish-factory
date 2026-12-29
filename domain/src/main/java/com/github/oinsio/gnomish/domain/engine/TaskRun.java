package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.domain.pipeline.SignalSource;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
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
 *       unless a human must answer it ({@link #replyRequired}), which is {@link RunChange.StillAsked} (row 15);
 *   <li>an abort, or a pause recorded at a position that is no gate, returned with no reply
 *       continues from the state as recorded (row 14); a reply on either is refused;
 *   <li>a completion, or no outcome, refuses both returns, and a pause at its gate refuses the bare
 *       one, whose event is {@code Approve}; a reply at a gate is judged by its line, below.
 * </ul>
 *
 * <p>A decision that gives a signal moves the task where {@link Advancement#positionOn} chooses
 * (rows 17, 19 and 22 of add-signal-transitions' state table, design D7, D16): an arbiter's
 * decision of a live round, a reply on an escalation, and a reply at a gate. Each lands in a visit
 * opened {@code signalled} that names the decision by its number, with the counts raised, a human's
 * after the working counts are reset. A
 * signal refused on a spent limit records the decision with the refusal and holds the rest of the
 * state (row 18), so the engine raises the transition-stopped escalation from the record ({@link
 * RefusedTransition}). A decision whose signal has no rule is an ordinary decision. A reply at a gate
 * that opens with no signal line is an approval with the reply recorded (row 21), and one whose
 * signal line gives no signal is refused (row 23). An approval, with a reply or with none, of a gate
 * whose pending signal lost its rule, or whose stage left the law, is {@link RunChange.Mismatched} and
 * records nothing; the reply's own signal is followed before that is asked (design D25). A reply, a bare return and an
 * approval are human acts and reset the working counts; an arbiter's decision resets nothing (design
 * D6, FR8).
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
 * <p>Implements FR9, FR14, G5 of model-task-run-aggregate; FR6, FR7, FR8, FR11, FR12,
 * FR15 of add-signal-transitions.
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
        if (state.atGate()) {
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

    /**
     * Whether the recorded outcome is the park of the gate this run stands at, so that a human who
     * returns the task has read that park and a reply answers it: the checkpoint that names the gate, or
     * a pipeline mismatch, which a run at a gate ends with when the law lost what the gate rests on
     * (design D25 of add-signal-transitions). An outcome recorded before the gate was reached, an
     * earlier stage's pause or an escalation of a round, is no park of it.
     *
     * <p>Implements FR11, FR15 of add-signal-transitions.
     */
    public boolean parkedAtGate() {
        return state.position() instanceof Position.AwaitingApproval(var gate)
                && switch (outcome) {
                    case RecordedOutcome.Paused(var passed) -> passed.equals(gate);
                    case RecordedOutcome.Escalated(var report) -> report instanceof EscalationReport.PipelineMismatch;
                    case null, default -> false;
                };
    }

    /** The run state with no outcome recorded: the round list and the visit's opening decide. */
    private RunState resumable() {
        if (!state.attempts().isEmpty()) {
            return new RunState.InProgress();
        }
        return state.visitOpenedByDecision() ? new RunState.Answered() : new RunState.Created();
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
            case RunCommand.ReturnWithReply(var answer, var definition) -> returnWithReply(answer, definition);
            case RunCommand.ReturnWithoutReply() -> returnWithoutReply();
            case RunCommand.ArbiterDecided(var decision, var definition) -> arbiterDecided(decision, definition);
            case RunCommand.Approve(var gate, var definition) -> approve(gate, definition);
            case RunCommand.End(var ended, var trackerWrite) -> end(ended, trackerWrite);
        };
    }

    /**
     * Whether a bare return of an escalation of this kind leaves its question open: true for a
     * question the gnome asked and for a stopped transition, which a human must decide (design D11
     * of add-signal-transitions). The one test of a question (design D8, D12 of
     * model-task-run-aggregate); the park comment reads it to choose its sentence (D16).
     *
     * @param report the escalation; never null
     * @return {@code true} only for {@link EscalationReport.DecisionNeeded} and {@link
     *     EscalationReport.TransitionStopped}
     */
    public static boolean replyRequired(EscalationReport report) {
        return switch (report) {
            case EscalationReport.DecisionNeeded ignored -> true;
            case EscalationReport.TransitionStopped ignored -> true;
            case EscalationReport.AttemptsExhausted ignored -> false;
            case EscalationReport.CannotVerify ignored -> false;
            case EscalationReport.PipelineMismatch ignored -> false;
            case EscalationReport.CannotExecute ignored -> false;
            case EscalationReport.BudgetExhausted ignored -> false;
        };
    }

    // A reply at a gate is judged by its line before the outcome is read, since a gate waits for a
    // human whatever the outcome says (rows 21 to 23 of add-signal-transitions).
    private RunChange returnWithReply(DecisionBuilder.Answer answer, PipelineDefinition definition) {
        var decision = answer.decision();
        if (state.position() instanceof Position.AwaitingApproval(var gate)) {
            // The reply's own signal is asked first: it replaces the pending one, whose rule then decides nothing.
            if (opensWithSignal(answer) && RecordedRuleCheck.holdsStage(definition, gate)) {
                return followed(decision, gate, SignalSource.HUMAN, definition)
                        .orElseGet(() -> new RunChange.Refused(RunRefusal.REPLY_AT_GATE));
            }
            return opened(context.withDecision(decision), definition);
        }
        return switch (outcome) {
            case null -> new RunChange.Refused(RunRefusal.NO_OUTCOME);
            case RecordedOutcome.Escalated ignored -> decidedBy(decision, SignalSource.HUMAN, definition);
            case RecordedOutcome.Aborted ignored -> new RunChange.Refused(RunRefusal.NOT_AN_ESCALATION);
            case RecordedOutcome.Paused ignored -> new RunChange.Refused(RunRefusal.NOT_AN_ESCALATION);
            case RecordedOutcome.Completed ignored -> new RunChange.Refused(RunRefusal.NOT_AN_ESCALATION);
        };
    }

    /**
     * Whether the reply opened with a line that meant a signal, followed or not: the decision carries
     * the signal, or the builder handed the line back. The one test between approving a gate and
     * judging a signal there, so a mistyped signal never reads as an approval (design D12, NFR-S2 of
     * add-signal-transitions).
     */
    private static boolean opensWithSignal(DecisionBuilder.Answer answer) {
        return answer.decision().signal() != null
                || answer.unhonoured().orElse(null) instanceof UnhonouredLine.OfSignal;
    }

    private RunChange returnWithoutReply() {
        return switch (outcome) {
            case null -> new RunChange.Refused(RunRefusal.NO_OUTCOME);
            case RecordedOutcome.Escalated(var report) -> resumedOrAsked(report);
            case RecordedOutcome.Aborted ignored -> cleared(context, state);
            case RecordedOutcome.Paused ignored ->
                state.atGate() ? new RunChange.Refused(RunRefusal.NOT_AN_ESCALATION) : cleared(context, state);
            case RecordedOutcome.Completed ignored -> new RunChange.Refused(RunRefusal.NOT_AN_ESCALATION);
        };
    }

    private RunChange resumedOrAsked(EscalationReport report) {
        return replyRequired(report) ? new RunChange.StillAsked(report) : cleared(context, state.resumed());
    }

    private RunChange arbiterDecided(Decision decision, PipelineDefinition definition) {
        if (outcome != null) {
            return new RunChange.Refused(RunRefusal.OUTCOME_RECORDED);
        }
        return decidedBy(decision, SignalSource.ARBITER, definition);
    }

    /**
     * What a decision of {@code source} at a stage changes: what its signal's rule makes of it ({@link
     * #followed}), or, when no rule takes it, the decided visit — the arbiter's, which resets nothing,
     * or a human's, which resets the working counts (rows 7 and 9).
     */
    private RunChange decidedBy(Decision decision, SignalSource source, PipelineDefinition definition) {
        Optional<RunChange> bySignal = state.position() instanceof Position.AtStage(var stage)
                ? followed(decision, stage, source, definition)
                : Optional.empty();
        return bySignal.orElseGet(() -> cleared(
                context.withDecision(decision), source == SignalSource.HUMAN ? state.humanDecided() : state.decided()));
    }

    /**
     * What the signal {@code decision} gives at {@code stage} makes of it, by {@link Advancement}'s
     * answer: the signalled transition when it chooses a position (rows 17, 19 and 22 of
     * add-signal-transitions), the stopped transition when it refuses (row 18), and nothing when no
     * rule takes the signal, or the decision gives none.
     *
     * <p>Only an arbiter's signal is ever refused. A human's is judged against counts its own act set
     * to zero ({@link TaskState#countsFor}), and a limit is at least one.
     */
    private Optional<RunChange> followed(
            Decision decision, String stage, SignalSource source, PipelineDefinition definition) {
        return switch (choiceOf(decision, stage, source, definition)) {
            case PositionChoice.Chosen chosen -> Optional.of(moved(decision, chosen));
            case PositionChoice.Refused refused -> Optional.of(stopped(decision, refused, source));
            case PositionChoice.NoRule ignored -> Optional.empty();
        };
    }

    /**
     * A decision whose signal {@link Advancement} followed (rows 17, 19 and 22 of
     * add-signal-transitions): the decision is appended, and the visit the transition opens names it by
     * its number, the length of the list it was just appended to. The one writer of that number
     * (design D13 as amended, D16), so the list and the number cannot part.
     */
    private RunChange moved(Decision decision, PositionChoice.Chosen chosen) {
        var decided = context.withDecision(decision);
        return cleared(decided, state.signalled(chosen, decided.decisions().size()));
    }

    /**
     * {@link Advancement}'s answer for the signal {@code decision} gives at {@code stage}, judged
     * against the counts {@link TaskState#countsFor} the source and with no findings, since a decision
     * carries none; a decision that gives no signal has no rule.
     */
    private PositionChoice choiceOf(
            Decision decision, String stage, SignalSource source, PipelineDefinition definition) {
        var signal = decision.signal();
        return signal == null
                ? new PositionChoice.NoRule()
                : Advancement.positionOn(definition, stage, signal, source, state.countsFor(source), List.of());
    }

    /**
     * A decision whose signal {@link Advancement} refused on a spent limit (row 18 of
     * add-signal-transitions): the decision and the refusal of its transition are recorded together,
     * and the position, the visit, the rounds, the counts and the outcome are held. The one place a
     * refused decision lands.
     */
    private RunChange stopped(Decision decision, PositionChoice.Refused refused, SignalSource source) {
        return new RunChange.Applied(new TaskRun(
                context.withDecision(decision),
                state.refusing(new RefusedSignal(new EntryReason(refused.rule(), source), List.of())),
                outcome,
                lastEscalation,
                trackerWriteOwed));
    }

    private RunChange approve(Position.AwaitingApproval gate, PipelineDefinition definition) {
        if (!state.position().equals(gate)) {
            return new RunChange.Refused(RunRefusal.NOT_AT_GATE);
        }
        return opened(context, definition);
    }

    /**
     * The gate opened by an approval, with a reply recorded or with none (row 21 of
     * add-signal-transitions), or the mismatch when the law lost the rule of the pending signal or the
     * gate's stage (FR15): then nothing is recorded, a reply included.
     */
    private RunChange opened(TaskContext approvedContext, PipelineDefinition definition) {
        return RecordedRuleCheck.missing(definition, state)
                .<RunChange>map(RunChange.Mismatched::new)
                .orElseGet(() -> cleared(approvedContext, state.approved(definition)));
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
