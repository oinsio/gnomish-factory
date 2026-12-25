package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.engine.port.Workspace;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;
import java.util.Objects;

/**
 * The pure orchestrator that drives one task from its recorded {@link TaskState} to a terminal
 * {@link TaskOutcome} (design D1): {@link #run} takes the pipeline, the task context, the recorded
 * state, the opaque workspace and the {@link EnginePorts} bundle, and returns an outcome the caller
 * acts on — the engine touches no tracker, filesystem or git, and escalation is a returned value.
 * <p>Reentrant and free of shared mutable state: an {@code Engine} holds nothing, so one instance
 * drives concurrent runs with independent ports safely (NFR-R1). Every run is framed by a {@link
 * EngineEvent.RunStarted} and a {@link EngineEvent.TaskFinished} emitted through the shared
 * swallow-and-log {@link Events#emit} helper, so a wrapper always sees the run begin and end (D7).
 *
 * <p>Implements FR1, FR5, FR8, FR9, FR12, FR14, NFR-S1 of add-stage-engine (work only behind ports).
 */
public final class Engine {

    /**
     * Runs the task from its recorded {@code state} through {@code definition} to a terminal {@link
     * TaskOutcome}, between {@link EngineEvent.RunStarted} and {@link EngineEvent.TaskFinished} on every
     * path (FR12): the pre-flight terminals that reach no round ({@link EnginePreflight}) first,
     * otherwise the stage attempt loop from the stage it admits. Every outcome carries the context the
     * run ended with — {@code context} plus every arbiter decision of the run — produced here once
     * (D15 of add-decision-arbiter). Implements FR1, FR5, FR8, FR9, FR12 of add-stage-engine;
     * FR2, FR6 of make-checkpoint-gate-durable; FR13 of define-executor-contract; FR20 of
     * migrate-verify-to-executor-contract; FR8, FR9 of add-decision-arbiter.
     *
     * @param definition the pipeline whose stages the run advances through; never null
     * @param context the task's identity and human decisions; never null
     * @param state the recorded state the run resumes from; never null
     * @param workspace the opaque working copy the run operates on; never null
     * @param ports the collaborators the engine drives; never null
     * @return the terminal outcome of the run; never null
     */
    public TaskOutcome run(
            PipelineDefinition definition,
            TaskContext context,
            TaskState state,
            Workspace workspace,
            EnginePorts ports) {
        var listener = ports.listener();
        var resumed = resumedFrom(state);
        Events.emit(
                listener,
                new EngineEvent.RunStarted(
                        context.taskId(), resumed.position(), resumed.attemptsUsed(), resumed.totals()));
        var outcome =
                switch (new EnginePreflight(definition, ports).admit(context, state)) {
                    case EnginePreflight.Admission.Ended(var ended) -> ended;
                    case EnginePreflight.Admission.Admitted(var admitted, var recorded, var stage) ->
                        runStages(definition, admitted, recorded, workspace, ports, stage);
                };
        Events.emit(listener, new EngineEvent.TaskFinished(context.taskId(), outcome));
        return outcome;
    }

    /**
     * The state a round starts its stage's history from: {@link TaskState#startOfStage} of the last
     * persisted state (FR4 of harden-task-branch-contract), with the open round's pending entries read
     * before it empties them — a pending commit of a stage's first round carries the previous stage's
     * pass (D21 item 12, D22 of migrate-verify). The persisted state itself is what a round's pending
     * write carries ({@link StageAttemptLoop}); this view gives the round its number and feedback.
     */
    static TaskState resumedFrom(TaskState recorded) {
        TaskState normalized = recorded.startOfStage();
        var entries = recorded.pendingPolls();
        return normalized.pendingPolls().equals(entries) ? normalized : normalized.withPendingPolls(entries);
    }

    /**
     * Drives the run stage to stage from the resolved {@code stage}, delegating each stage to a
     * reused {@link StageAttemptLoop} and applying advancement between stages (FR8). The loop and
     * its {@link VerifyOrchestrator} are built once per run from the ports, so the engine holds no
     * shared mutable state and concurrent runs stay isolated (NFR-R1).
     *
     * <p>Each iteration runs the current stage: a {@link StageResult.Terminal} ends the run; a {@link
     * StageResult.Passed} continues from the position its round commit recorded, exhaustively (design
     * D5 of model-task-run-aggregate): the pass transition asked {@link Advancement} for it, and the
     * engine chooses none of its own. {@link Position.AtStage} runs the stage it names next, from the
     * passing round's persisted state, which resets the history itself (FR14; {@link #resumedFrom};
     * D21 item 12 of migrate-verify). {@link Position.PipelineEnd} completes with {@link
     * TaskState#completed} (design D4). {@link Position.AwaitingApproval} pauses with exactly the
     * state the round persisted, the position at the gate (FR1 of make-checkpoint-gate-durable, D1).
     *
     * <p>Implements FR8, FR14 of add-stage-engine; FR1 of make-checkpoint-gate-durable; FR5, FR6 of
     * model-task-run-aggregate.
     */
    private static TaskOutcome runStages(
            PipelineDefinition definition,
            TaskContext context,
            TaskState state,
            Workspace workspace,
            EnginePorts ports,
            StageDefinition stage) {
        // One owner of pending work for the run's checks and its transform rounds alike (design D11
        // of extract-agent-round-runner): a check enters it through CheckRounds, a round through TransformRound.
        var poll = new PendingPoll(ports.executor(), ports.persistence(), ports.time(), ports.listener());
        var checkRounds = new CheckRounds(ports, poll);
        var verifyOrchestrator = new VerifyOrchestrator(
                checkRounds, ports.describedExecutors(), ports.time().clock(), ports.listener(), ports.chainEnd());
        var loop = new StageAttemptLoop(ports, verifyOrchestrator, poll, definition);
        var currentState = state;
        var currentStage = stage;
        var currentContext = context; // with every arbiter decision so far (FR5 of add-decision-arbiter)
        while (true) {
            var result = loop.run(currentContext, currentState, workspace, currentStage);
            if (result instanceof StageResult.Terminal(var outcome)) {
                return outcome;
            }
            var passed = (StageResult.Passed) result;
            // D5 of model-task-run-aggregate: the pass commit already recorded where the task goes;
            // the run continues from that position and chooses none of its own (FR5, FR6).
            switch (passed.state().position()) {
                case Position.AtStage(var name) -> {
                    currentState = passed.state();
                    currentContext = passed.context();
                    currentStage = recordedStage(definition, name);
                }
                case Position.PipelineEnd ignored -> {
                    return new TaskOutcome.Completed(passed.state().completed(), passed.context());
                }
                case Position.AwaitingApproval(var gate) -> {
                    // FR1 of make-checkpoint-gate-durable: the round commit already recorded the
                    // gate, AwaitingApproval(stage); the outcome carries exactly that persisted
                    // state — no in-memory advance past a gate no approval has opened.
                    return new TaskOutcome.Paused(passed.state(), passed.context(), gate);
                }
            }
        }
    }

    /**
     * The stage of {@code definition} the recorded position names: the pass transition chose it from
     * this pipeline ({@link Advancement#positionAfter}), so a name the pipeline does not declare is a
     * broken invariant, not an operator error.
     */
    private static StageDefinition recordedStage(PipelineDefinition definition, String name) {
        return Objects.requireNonNull(
                definition.findStage(name), "the recorded position names a stage the pipeline does not declare");
    }
}
