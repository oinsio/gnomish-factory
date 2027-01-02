package com.github.oinsio.gnomish.adapter.agent.program

import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.ConsultOutcome
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.DescribedExecutors
import com.github.oinsio.gnomish.domain.engine.Engine
import com.github.oinsio.gnomish.domain.engine.EngineEvent
import com.github.oinsio.gnomish.domain.engine.EnginePorts
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.PendingBounds
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskRun
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.fake.CheckRouting
import com.github.oinsio.gnomish.domain.engine.fake.FakeWorkspace
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryTaskRun
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualSleeper
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.port.AttemptDelivery
import com.github.oinsio.gnomish.domain.engine.port.DecisionRound
import com.github.oinsio.gnomish.domain.engine.port.PendingTurn
import com.github.oinsio.gnomish.domain.engine.port.RoundIdentity
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskProbe
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.engine.port.VerifyChainEnd
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.DecisionsSection
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.Threshold
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.executorcontract.ExecutorContractJson
import com.github.oinsio.gnomish.executorcontract.ExecutorResult
import com.github.oinsio.gnomish.executorcontract.FailureClass
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.executorcontract.ProviderHold
import com.github.oinsio.gnomish.executorcontract.Role
import com.github.oinsio.gnomish.executorcontract.Status
import com.github.oinsio.gnomish.executorcontract.Usage
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import spock.lang.Specification

/**
 * The fixture of {@link ProviderHoldVerdictSpec} (FR4, NFR-R3 of add-subscription-limit-gate; design
 * D3): the real {@link Engine} on in-memory persistence and virtual time, over a stage executor and a
 * check executor whose contract results go through the one round mapping ({@link ProgramResultMapping})
 * in the role of each, and a decision round whose result goes through the consult's ({@link
 * ConsultResultMapping}). One stage {@code build}, verified by one judge check; a pickup is one engine
 * run from a given state.
 */
abstract class ProviderHoldVerdictSpecBase extends Specification {


    static final TaskContext CONTEXT = new TaskContext('TASK-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), [])

    static final VerifyCheck.Executor JUDGE = new VerifyCheck.Executor(VerifyCheck.Token.JUDGE, 'judge', 'criteria.md', [:],
    Duration.ZERO, Duration.ZERO, VerifyCheck.TimeoutClass.QUALITY, [], Threshold.DEFAULT, [], Severity.DEFAULT)

    static final DecisionsSection DECISIONS =
    new DecisionsSection(new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'opus', [:]), 'rules.md', 3, DecisionScope.TASK)

    def stages = new MappedRounds(Role.TRANSFORM)
    def checks = new MappedRounds(Role.VERDICT)
    def persistence = new InMemoryAttemptPersistence()
    def arbiter = new MappedArbiter(persistence)
    def listener = new RecordingEventListener()

    /** Each request answered by the next contract result, mapped through the one mapping in the given role. */
    static class MappedRounds implements StageExecutor {
        final Role role
        final List<ExecutorResult> answers = []
        final List<Integer> attempts = []

        MappedRounds(Role role) {
            this.role = role
        }

        @Override
        ExecutionResult execute(StageExecutor.Request request) {
            attempts << request.attempt()
            ProgramResultMapping.toEngine('acme', role,
                    new AttemptKey(request.context().taskId(), request.stage().name(), request.attempt()), answers.removeFirst(), [], [])
        }

        @Override
        ExecutionResult poll(StageExecutor.Request request, PendingTurn turn) {
            throw new UnsupportedOperationException('no round goes pending here')
        }
    }

    /**
     * A consult answered by the next contract result, mapped through the consult's one mapping; a
     * decision is applied through {@link InMemoryTaskRun} over the spec's persistence (design D23 of
     * model-task-run-aggregate).
     */
    static class MappedArbiter implements DecisionRound {
        final List<ExecutorResult> answers = []
        final List<Decision> recorded = []
        final InMemoryTaskRun run

        MappedArbiter(InMemoryAttemptPersistence persistence) {
            this.run = new InMemoryTaskRun(CONTEXT, persistence)
        }

        @Override
        ConsultOutcome consult(StageExecutor.Request round, Stop.DecisionNeeded request) {
            ConsultResultMapping.toConsult('arbiter', request, answers.removeFirst(), [], [])
        }

        @Override
        TaskRun record(String taskId, Decision decision, PipelineDefinition definition) {
            recorded << decision
            run.record(taskId, decision, definition)
        }
    }

    static ExecutorResult hold(InfrastructureReason reason = InfrastructureReason.QUOTA) {
        new ExecutorResult(Status.FAILED, FailureClass.INFRASTRUCTURE, null, UntrustedText.agent('weekly limit reached'),
                null, Usage.absent(), [], null, null, null, reason, new ProviderHold(1_800_000_000L, ['opus']))
    }

    static ExecutorResult completed() {
        new ExecutorResult(Status.COMPLETED, null, null, null, null, Usage.absent(), [])
    }

    static ExecutorResult red() {
        new ExecutorResult(Status.FAILED, FailureClass.QUALITY, null, UntrustedText.agent('tests are red'), null, Usage.absent(), [])
    }

    static ExecutorResult passed() {
        new ExecutorResult(Status.COMPLETED, null, null, null,
                ExecutorContractJson.reader().readTree(
                        '{"kind":"verdict","sarif":{"version":"2.1.0","runs":[{"tool":{"driver":{"name":"judge"}},"results":[]}]}}'), Usage.absent(), [])
    }

    static PipelineDefinition pipeline(int limit, DecisionsSection decisions = null) {
        new PipelineDefinition('1', new AutonomyLimits(limit), [
            new StageDefinition('build', 'purpose', [], [], new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'opus', [:]),
            'instructions.md', [JUDGE], new AutonomyLimits(limit), AdvancementMode.AUTO, false, decisions)
        ])
    }

    EnginePorts ports(StageExecutor stageRounds = stages) {
        def clock = new VirtualClock()
        new EnginePorts(new CheckRouting(stageRounds, checks), listener, persistence,
                VirtualTimeEquipment.on(clock, new VirtualSleeper(clock)), AttemptDelivery.assumedDelivered(),
                DescribedExecutors.none(), RoundIdentity.inPlace(), PendingBounds.DEFAULTS, VerifyChainEnd.unscoped(),
                RuntimeDiskProbe.noRuntime(), arbiter)
    }

    TaskOutcome pickup(PipelineDefinition definition, TaskState state, StageExecutor stageRounds = stages) {
        new Engine().run(definition, CONTEXT, state, new FakeWorkspace(), ports(stageRounds))
    }

    boolean nothingEnded() {
        listener.events.findAll {
            it instanceof EngineEvent.TaskFinished || it instanceof EngineEvent.AttemptFinished
        }.isEmpty()
    }
}
