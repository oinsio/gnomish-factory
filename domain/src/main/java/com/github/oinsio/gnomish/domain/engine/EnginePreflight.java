package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;

/**
 * The {@link Engine}'s pre-flight: what a run's recorded state resolves to before any round starts.
 * It ends the run on the terminals that need no round — the pipeline's end, a gate, a stage the
 * pipeline no longer declares, a recorded stop, a spent attempt limit, a changed executor version —
 * or admits the stage the run's rounds start from. It invokes no port but one: the {@link
 * DecisionTransition} it hands a recorded {@link Stop.DecisionNeeded} to may land the decision a
 * recorded consult made (D12 of add-decision-arbiter), and the stage is then admitted from the reset
 * state with the decision in its context.
 *
 * <p>Built per run over the run's pipeline and ports; holds nothing mutable.
 *
 * <p>Implements FR5, FR8, FR9 of add-stage-engine; FR2, FR6 of make-checkpoint-gate-durable; FR13 of
 * define-executor-contract; NFR-R1 of add-decision-arbiter.
 */
final class EnginePreflight {

    private final PipelineDefinition definition;
    private final EnginePorts ports;

    /**
     * @param definition the pipeline the run advances through; never null
     * @param ports the run's collaborators; never null
     */
    EnginePreflight(PipelineDefinition definition, EnginePorts ports) {
        this.definition = definition;
        this.ports = ports;
    }

    /** What the pre-flight resolved: the run ended, or a stage admitted to run its rounds. */
    sealed interface Admission {

        /** The run ended with {@code outcome} before any round. */
        record Ended(TaskOutcome outcome) implements Admission {}

        /** The rounds start at {@code stage}, from {@code recorded}, in {@code context}. */
        record Admitted(TaskContext context, TaskState recorded, StageDefinition stage) implements Admission {}
    }

    /**
     * Resolves the run against its {@link Position} with an exhaustive switch (no {@code default}):
     * {@link Position.PipelineEnd} completes (FR8); {@link Position.AwaitingApproval} is a {@link
     * EscalationReport.PipelineMismatch} for a stage the pipeline no longer declares (FR9), else it
     * pauses at the gate again (FR2 of make-checkpoint-gate-durable); {@link Position.AtStage} goes to
     * {@link #atStage}. Every outcome carries the {@link Engine#resumedFrom} view of {@code recorded}.
     *
     * @param context the task's identity and decisions; never null
     * @param recorded the recorded state the run resumes from; never null
     * @return the run's end, or the stage it admits; never null
     */
    Admission admit(TaskContext context, TaskState recorded) {
        var state = Engine.resumedFrom(recorded);
        return switch (state.position()) {
            case Position.PipelineEnd ignored -> new Admission.Ended(new TaskOutcome.Completed(state, context));
            case Position.AtStage atStage -> atStage(context, recorded, atStage.name());
            // FR2 of make-checkpoint-gate-durable: the position is the gate — the run pauses
            // again, invoking no port, until the approval write moves the position past it. A
            // stale gate name is a PipelineMismatch first (FR9), as for AtStage.
            case Position.AwaitingApproval gate ->
                new Admission.Ended(
                        definition.findStage(gate.stage()) == null
                                ? mismatch(state, context, gate.stage())
                                : new TaskOutcome.Paused(state, context, gate.stage()));
        };
    }

    /**
     * An {@link Position.AtStage} run: a stage absent from the pipeline is a {@code PipelineMismatch}
     * (FR9); a recorded {@link Stop.DecisionNeeded} is resumed by its owner, {@link
     * DecisionTransition#resumed} — re-raised, or a decided consult rolled forward and the stage
     * admitted from the reset state; any other recorded stop re-escalates through {@link
     * StopEscalation} (FR6 of make-checkpoint-gate-durable); otherwise the stage is {@link #admitted}.
     */
    private Admission atStage(TaskContext context, TaskState recorded, String stageName) {
        var state = Engine.resumedFrom(recorded);
        var stage = definition.findStage(stageName);
        if (stage == null) {
            return new Admission.Ended(mismatch(state, context, stageName));
        }
        if (!state.attempts().isEmpty() && state.attempts().getLast().stop() instanceof Stop.DecisionNeeded asked) {
            var journal = new AttemptJournal(ports.listener(), ports.persistence());
            return switch (new DecisionTransition(ports, journal, definition).resumed(context, state, stage, asked)) {
                case DecisionTransition.Next.Ended(var outcome) -> new Admission.Ended(outcome);
                case DecisionTransition.Next.Answered(var answered, var reset) -> admitted(answered, reset, stage);
            };
        }
        var stop = StopEscalation.recorded(state);
        if (stop.isPresent()) {
            return new Admission.Ended(new TaskOutcome.Escalated(state, context, stop.get()));
        }
        return admitted(context, recorded, stage);
    }

    /**
     * A stage with no recorded stop: a limit {@link TaskState#attemptsExhausted} judges spent is
     * {@link EscalationReport.AttemptsExhausted} (FR5; D7 of model-task-run-aggregate), an executor version differing from the task's pin is
     * a {@code PipelineMismatch} naming both (FR13 of define-executor-contract); otherwise the stage
     * is admitted from {@code recorded} itself.
     */
    private Admission admitted(TaskContext context, TaskState recorded, StageDefinition stage) {
        var state = Engine.resumedFrom(recorded);
        int limit = stage.limits().attemptLimit();
        if (state.attemptsExhausted(limit)) {
            return new Admission.Ended(
                    new TaskOutcome.Escalated(state, context, new EscalationReport.AttemptsExhausted(limit)));
        }
        var changed = ExecutorVersionCheck.compare(
                state.executorVersions(), ports.describedExecutors().all());
        if (changed.isPresent()) {
            return new Admission.Ended(new TaskOutcome.Escalated(state, context, changed.get()));
        }
        return new Admission.Admitted(context, recorded, stage);
    }

    /**
     * The {@link EscalationReport.PipelineMismatch} for a recorded position naming {@code stageName},
     * a stage the pipeline no longer declares (FR9). The branch-document mint (design D3): the name
     * came off a recorded position some instance wrote, and no stage of the pipeline vouches for it.
     */
    private static TaskOutcome mismatch(TaskState state, TaskContext context, String stageName) {
        return new TaskOutcome.Escalated(
                state,
                context,
                new EscalationReport.PipelineMismatch(
                        new MismatchCause.StaleStage(UntrustedText.branchDocument(stageName))));
    }
}
