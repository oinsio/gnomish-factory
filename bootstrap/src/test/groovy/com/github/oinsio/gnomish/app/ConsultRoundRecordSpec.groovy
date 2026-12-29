package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.adapter.agent.runner.FakeDialect
import com.github.oinsio.gnomish.adapter.law.PipelineLaw
import com.github.oinsio.gnomish.app.port.LifecycleEvents
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.ConsultOption
import com.github.oinsio.gnomish.domain.engine.ConsultOutcome
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.DescribedExecutors
import com.github.oinsio.gnomish.domain.engine.Engine
import com.github.oinsio.gnomish.domain.engine.EnginePorts
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.PendingBounds
import com.github.oinsio.gnomish.domain.engine.RunChange
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskRun
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.fake.CheckRouting
import com.github.oinsio.gnomish.domain.engine.fake.FakeWorkspace
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedCheckRounds
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedExecutor
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.port.AttemptDelivery
import com.github.oinsio.gnomish.domain.engine.port.DecisionRound
import com.github.oinsio.gnomish.domain.engine.port.RoundIdentity
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskProbe
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.engine.port.VerifyChainEnd
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText

/**
 * A decided consult is applied through the run's decision log (FR5, design D7, D12 of
 * add-decision-arbiter; FR14, design D17, D23 of model-task-run-aggregate): {@link
 * ConsultRound#record} applies the event "arbiter decided" through the lifecycle port the run's
 * assembly attached, once, and returns the run it applied. An assembly that attached none hands the
 * unattached log, which refuses, so the engine ends the run as aborted and runs no further round.
 */
class ConsultRoundRecordSpec extends ConsultRoundSpecBase {

    static final Decision DECISION = new Decision('keep it', 'plan', 'claude', null, DecisionScope.TASK)
    static final TaskContext TASK_CONTEXT = new TaskContext('TASK-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), [])
    static final TaskRun APPLIED = new TaskRun(TASK_CONTEXT.withDecision(DECISION), StartStates.at('plan').decided(), null, null, false)

    // FR5, D7, D12, D17: the decision is one event applied through the attached port, its run returned
    def "FR5: a decided consult is applied through the attached port, and its applied run returned"() {
        given:
        decisionLog = Mock(LifecycleEvents)
        def dialect = new FakeDialect()

        when:
        def run = consults(onHost(dialect), dialect, PipelineLaw.ofContent(['rules.md': RULES])).record('TASK-1', DECISION, RuleFreeLaw.DEFINITION)

        then:
        1 * decisionLog.apply('TASK-1', new RunCommand.ArbiterDecided(DECISION, RuleFreeLaw.DEFINITION)) >> new RunChange.Applied(APPLIED)
        0 * decisionLog._
        agentLaunches.isEmpty()

        and:
        run.is(APPLIED)
    }

    // Scenario: pipeline/decision-arbiter / A run with no decision log attached ends instead of continuing unrecorded
    def "D23: with no decision log attached, a decision is refused and the run ends aborted with no further round"() {
        given: 'the consult of an assembly that attached no decision log'
        def dialect = new FakeDialect()
        def consult = consults(onHost(dialect), dialect, PipelineLaw.ofContent(['rules.md': RULES]))
        def logs = LogCaptureSupport.attach('com.github.oinsio.gnomish.domain.engine.RoundFailures', Level.WARN)

        when: 'recording a decision on it'
        consult.record('TASK-1', DECISION, RuleFreeLaw.DEFINITION)

        then: 'it refuses'
        def refused = thrown(IllegalStateException)
        refused.message.contains('no decision log is attached to this run')

        when: 'an engine run whose arbiter decides records through that consult'
        def executor = new ScriptedExecutor()
        executor.scripted << asks()
        def arbiter = new DecisionRound() {
                    @Override
                    ConsultOutcome consult(StageExecutor.Request round, Stop.DecisionNeeded request) {
                        new ConsultOutcome.Decided(new ConsultOption.Gnome(UntrustedText.agent('keep it')), UntrustedText.agent('rule 1'), ExecutorUsage.none(), [])
                    }

                    @Override
                    TaskRun record(String taskId, Decision decision, PipelineDefinition definition) {
                        consult.record(taskId, decision, definition)
                    }
                }
        def outcome = new Engine().run(pipeline(), TASK_CONTEXT, StartStates.at('plan'), new FakeWorkspace(), ports(executor, arbiter))

        then: 'the run ends as aborted with the line of a failed decision record, and no further round runs'
        def aborted = outcome as TaskOutcome.Aborted
        aborted.failedAt() == new AttemptKey('TASK-1', 'plan', 0)
        aborted.cause().contains('no decision log is attached to this run')
        executor.requests.size() == 1
        logs.list*.level == [Level.ERROR]
        logs.list[0].formattedMessage.startsWith(OperatorEvent.DECISION_RECORD_FAILED.head())

        cleanup:
        logs.detach()
    }

    private static PipelineDefinition pipeline() {
        new PipelineDefinition('1', new AutonomyLimits(5), [
            new StageDefinition('plan', 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
            'instructions.md', [], new AutonomyLimits(5), AdvancementMode.AUTO, false, DECISIONS)
        ])
    }

    private static EnginePorts ports(ScriptedExecutor executor, DecisionRound arbiter) {
        new EnginePorts(CheckRouting.of(executor, new ScriptedCheckRounds(), new ScriptedCheckRounds(), new ScriptedCheckRounds()),
                new RecordingEventListener(), new InMemoryAttemptPersistence(), VirtualTimeEquipment.create(),
                AttemptDelivery.assumedDelivered(), DescribedExecutors.none(), RoundIdentity.inPlace(), PendingBounds.DEFAULTS,
                VerifyChainEnd.unscoped(), RuntimeDiskProbe.noRuntime(), arbiter)
    }

    private static ExecutionResult asks() {
        ExecutionResult.decisionNeeded(UntrustedText.agent('Keep the old endpoint?'),
                [
                    UntrustedText.agent('keep it'),
                    UntrustedText.agent('remove it')
                ], ExecutorUsage.none(), new ToolTrace(new AttemptKey('TASK-1', 'plan', 0), []), [])
    }
}
