package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.CheckRouting
import com.github.oinsio.gnomish.domain.engine.fake.FakeWorkspace
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryTaskRun
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedCheckRounds
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedExecutor
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualSleeper
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.port.AttemptDelivery
import com.github.oinsio.gnomish.domain.engine.port.DecisionRound
import com.github.oinsio.gnomish.domain.engine.port.RoundIdentity
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskProbe
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.engine.port.VerifyChainEnd
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.DecisionsSection
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * The fixture of the NeedsDecision transition specs (FR4, FR5, FR6, NFR-O1 of add-decision-arbiter;
 * design D1, D10): a real {@link Engine} over scripted ports, on virtual time, with a scripted {@link
 * DecisionRound} that answers each consult with the next scripted outcome and records every consult
 * and every decision it is asked to record, with the number of rounds persisted at that moment. A
 * decision is answered through {@link InMemoryTaskRun} over the spec's persistence (design D23 of
 * model-task-run-aggregate): the double applies the event to the last state the persistence holds,
 * and its {@code reset} entry is the state of the run it answered with.
 */
abstract class DecisionTransitionSpecBase extends Specification {

    static final FakeWorkspace WORKSPACE = new FakeWorkspace()
    static final TaskContext CONTEXT = new TaskContext('TASK-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), [])
    static final DecisionsSection DECISIONS =
    new DecisionsSection(new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'opus', [:]), 'rules.md', 3, DecisionScope.TASK)
    static final ExecutorUsage CONSULT_USAGE = new ExecutorUsage(null, [],
    ['opus': new ModelUsage(new TokenUsage(120, 30, 0, 0), null)])

    def executor = new ScriptedExecutor()
    def builtinRunner = new ScriptedCheckRounds()
    def persistence = new InMemoryAttemptPersistence()
    def listener = new RecordingEventListener()
    def clock = new VirtualClock(Instant.parse('2026-12-06T10:00:00Z'))
    def arbiter = new ScriptedArbiter(persistence)

    /** The process dying inside the decision append: nothing after it runs. */
    static class Kill extends Error {}

    /**
     * The state the live run leaves when it dies at the decision append after the asking round's
     * commit: the asking round committed with its consult outcome, the decision not.
     */
    TaskState killedAtDecisionCommit(StageDefinition stage, ConsultOutcome.Decided outcome) {
        def killing = new ScriptedArbiter(persistence) {
                    @Override
                    TaskRun record(String taskId, Decision decision, PipelineDefinition definition) {
                        throw new Kill()
                    }
                }
        killing.outcomes << outcome
        executor.scripted << asks()
        try {
            new Engine().run(pipeline(stage), CONTEXT, StartStates.at(stage.name()), WORKSPACE, portsWith(killing))
            assert false: 'the live run was not killed at the decision append'
        } catch (Kill ignored) {
            // the kill: the asking round is committed, the decision is not
        }
        assert persistence.entries.size() == 1
        persistence.entries.last().state
    }

    /** The run's ports with {@code other} as the decision-round port. */
    EnginePorts portsWith(ScriptedArbiter other) {
        def base = ports()
        new EnginePorts(base.executor(), listener, persistence, base.time(), base.attemptDelivery(), base.describedExecutors(),
                base.roundIdentity(), base.pendingBounds(), base.chainEnd(), base.diskProbe(), other)
    }

    EnginePorts ports() {
        new EnginePorts(CheckRouting.of(executor, builtinRunner, new ScriptedCheckRounds(), new ScriptedCheckRounds()),
                listener, persistence, VirtualTimeEquipment.on(clock, new VirtualSleeper(clock)), AttemptDelivery.assumedDelivered(),
                DescribedExecutors.none(), RoundIdentity.inPlace(), PendingBounds.DEFAULTS, VerifyChainEnd.unscoped(),
                RuntimeDiskProbe.noRuntime(), arbiter)
    }

    static StageDefinition stage(String name, DecisionsSection decisions = DECISIONS) {
        new StageDefinition(name, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [
            VerifyChecks.builtin('files_exist', [:])
        ], new AutonomyLimits(5), AdvancementMode.AUTO,
        false, decisions)
    }

    static PipelineDefinition pipeline(StageDefinition... stages) {
        new PipelineDefinition('1', new AutonomyLimits(5), stages.toList())
    }

    TaskOutcome run(PipelineDefinition definition, TaskState state = TaskState.atStart(definition)) {
        new Engine().run(definition, CONTEXT, state, WORKSPACE, ports())
    }

    static ExecutionResult completed() {
        ExecutionResult.completed(ExecutorUsage.none(), new ToolTrace(new AttemptKey('TASK-1', 'plan', 0), []), [])
    }

    static ExecutionResult asks() {
        ExecutionResult.decisionNeeded(UntrustedText.agent('Keep the old endpoint?'),
                [
                    UntrustedText.agent('keep it'),
                    UntrustedText.agent('remove it')
                ],
                ExecutorUsage.none(), new ToolTrace(new AttemptKey('TASK-1', 'plan', 0), []), [])
    }

    static ExecutionResult limit() {
        new ExecutionResult(new ExecutionResult.Failed(ExecutionResult.FailureClass.LIMIT, UntrustedText.agent('token bound 1000'), [], null),
        null, ExecutorUsage.none(), new ToolTrace(new AttemptKey('TASK-1', 'plan', 0), []), [])
    }

    static ConsultOutcome.Decided decided(String rationale = 'rule 1') {
        new ConsultOutcome.Decided(new ConsultOption.Gnome(UntrustedText.agent('keep it')), rationale == null ? null : UntrustedText.agent(rationale), CONSULT_USAGE, [])
    }

    /** A {@link DecisionRound} answering scripted outcomes, recording each consult and decision. */
    static class ScriptedArbiter implements DecisionRound {

        final InMemoryAttemptPersistence persistence
        final List<Object> outcomes = []
        final List<List> consults = []
        final List<Map> recorded = []
        RuntimeException recordFailure

        final InMemoryTaskRun run

        ScriptedArbiter(InMemoryAttemptPersistence persistence) {
            this.persistence = persistence
            this.run = new InMemoryTaskRun(CONTEXT, persistence)
        }

        @Override
        ConsultOutcome consult(StageExecutor.Request round, Stop.DecisionNeeded request) {
            consults << [
                round,
                request,
                persistence.entries.size()
            ]
            def next = outcomes.remove(0)
            if (next instanceof RuntimeException) {
                throw next
            }
            next as ConsultOutcome
        }

        @Override
        TaskRun record(String taskId, Decision decision, PipelineDefinition definition) {
            if (recordFailure != null) {
                throw recordFailure
            }
            def persisted = persistence.entries.size()
            def applied = run.record(taskId, decision, definition)
            recorded << [taskId: taskId, decision: decision, reset: applied.state(), persisted: persisted]
            applied
        }
    }
}
