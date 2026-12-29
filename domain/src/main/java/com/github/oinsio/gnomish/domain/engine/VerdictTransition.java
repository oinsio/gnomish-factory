package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.engine.port.EngineEventListener;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.domain.pipeline.SignalSource;
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;
import java.util.List;

/**
 * The engine's one transition on a round's verdict: the routing of a {@link RoundOutcome.Judged}
 * round, which {@link StageAttemptLoop} hands here whole, as it hands a stopped one to {@link
 * DecisionTransition}. The verdict comes from the verify chain, or is the {@link Verdict.Fail} of an
 * executor-reported {@code failed/quality} round (FR7 of define-executor-contract).
 *
 * <p>The sequence: the round recorded into a new {@link TaskState} by the state's own writer for the
 * verdict (FR13); that state committed through the {@link AttemptJournal}, a thrown persist ending
 * the run (FR11); {@link EngineEvent.TransitionTaken} when the commit landed a signalled transition;
 * then where the recorded round leads:
 *
 * <ul>
 *   <li>{@link Verdict.Fail} burns an attempt: the stage is retried (FR4), or escalates {@link
 *       EscalationReport.AttemptsExhausted} at its resolved limit (FR5). A signal of the round is
 *       ignored (row 16 of add-signal-transitions).
 *   <li>{@link Verdict.CannotVerify} is recorded unburned and escalates {@link
 *       EscalationReport.CannotVerify} from the recorded stop (FR4).
 *   <li>{@link Verdict.Pass} ends the stage. The pass and the position it implies are one transition,
 *       so they are one commit (FR4 of harden-task-branch-contract): the exit, the gate, or where the
 *       round's signal leads, chosen by {@link TaskState#recordPassAndAdvance} from the record and
 *       never here (design D6 of model-task-run-aggregate; D7 of add-signal-transitions). A round
 *       whose signal a spent limit refused is recorded as passed with the position held, and {@link
 *       RefusedTransition} reads that back from the record: {@link EngineEvent.TransitionRefused} is
 *       emitted once, here, and the run escalates {@link EscalationReport.TransitionStopped} (row 14
 *       of add-signal-transitions; D11).
 * </ul>
 *
 * <p>Holds only immutable collaborators, so it is reentrant (NFR-R1).
 *
 * <p>Implements FR4, FR5, FR8, FR11, FR13 of add-stage-engine; FR4 of harden-task-branch-contract;
 * FR1 of make-checkpoint-gate-durable; FR13 of define-executor-contract (the version pin rides each
 * round writer); FR5, FR6, FR7, NFR-O1 of add-signal-transitions.
 */
final class VerdictTransition {

    private final EngineEventListener listener;
    private final AttemptJournal journal;
    private final DescribedExecutors described;
    private final PipelineDefinition definition;

    /**
     * @param ports the run's collaborators: the event listener and the described executors every
     *     round writer pins from; never null
     * @param journal the run's round journal the round is committed through; never null
     * @param definition the pipeline a passing round advances along; never null
     */
    VerdictTransition(EnginePorts ports, AttemptJournal journal, PipelineDefinition definition) {
        this.listener = ports.listener();
        this.journal = journal;
        this.described = ports.describedExecutors();
        this.definition = definition;
    }

    /** Where a judged round leads: the stage resolved, or it is tried again. */
    sealed interface Next {

        /** The stage ended with {@code result}: it passed, or the run ended within it. */
        record Resolved(StageResult result) implements Next {}

        /** The attempt is burned and the limit is not reached: the next round starts from {@code state}. */
        record Retried(TaskState state) implements Next {}
    }

    /**
     * Routes one judged round (the class javadoc's sequence).
     *
     * @param context the task context the round ran in; never null
     * @param current the state the round is recorded onto; never null
     * @param stage the stage the round ran; never null
     * @param judged the judged round; never null
     * @return where the round leads; never null
     */
    Next route(TaskContext context, TaskState current, StageDefinition stage, RoundOutcome.Judged judged) {
        var recorded = recorded(current, stage, judged);
        var aborted = journal.commit(context, recorded, judged.key(), judged.trace());
        if (aborted != null) {
            return new Next.Resolved(new StageResult.Terminal(aborted));
        }
        TransitionEvents.taken(context.taskId(), current, recorded).ifPresent(taken -> Events.emit(listener, taken));
        return switch (judged.verdict()) {
            case Verdict.Pass ignored -> passedOrStopped(context, recorded);
            case Verdict.Fail ignored -> retriedOrExhausted(context, recorded, stage);
            case Verdict.CannotVerify ignored ->
                escalated(
                        context,
                        recorded,
                        StopEscalation.of(judged.record().stop()).orElseThrow());
        };
    }

    /** The round recorded by the writer its verdict names: a failure burns one attempt (FR13). */
    private TaskState recorded(TaskState current, StageDefinition stage, RoundOutcome.Judged judged) {
        var ran = described.ranBy(stage);
        return switch (judged.verdict()) {
            case Verdict.Pass ignored ->
                current.recordPassAndAdvance(
                        judged.record(),
                        judged.signal().map(RoundSignal::findings).orElse(List.of()),
                        stage,
                        definition,
                        ran);
            case Verdict.Fail ignored -> current.recordQualityFailure(judged.record(), ran);
            case Verdict.CannotVerify ignored -> current.recordUnburnedRound(judged.record(), ran);
        };
    }

    /**
     * The committed pass ends the stage, or a limit refused its signal and the run stops (rows 13, 14
     * of add-signal-transitions). The refusal is announced here, where it is first decided; a pickup
     * that reads it from the record announces nothing (NFR-O1).
     */
    private Next passedOrStopped(TaskContext context, TaskState recorded) {
        var refusal = RefusedTransition.recorded(definition, recorded);
        if (refusal.isEmpty()) {
            return new Next.Resolved(new StageResult.Passed(recorded, context));
        }
        var refused = refusal.get();
        Events.emit(listener, new EngineEvent.TransitionRefused(context.taskId(), refused, SignalSource.STAGE));
        return escalated(context, recorded, TransitionStoppedReport.of(refused, recorded));
    }

    /**
     * The failed round's stage is tried again, or its limit is spent, by the one rule of {@link
     * TaskState#attemptsExhausted} (FR5; D7 of model-task-run-aggregate): the escalated state holds
     * every failed round of the stage, so it alone renders the escalation (UX1).
     */
    private static Next retriedOrExhausted(TaskContext context, TaskState recorded, StageDefinition stage) {
        int limit = stage.limits().attemptLimit();
        return recorded.attemptsExhausted(limit)
                ? escalated(context, recorded, new EscalationReport.AttemptsExhausted(limit))
                : new Next.Retried(recorded);
    }

    private static Next escalated(TaskContext context, TaskState recorded, EscalationReport report) {
        return new Next.Resolved(new StageResult.Terminal(new TaskOutcome.Escalated(recorded, context, report)));
    }
}
