package com.github.oinsio.gnomish.status

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.ConsultOption
import com.github.oinsio.gnomish.domain.engine.ConsultOutcome
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.DescribedExecutors
import com.github.oinsio.gnomish.domain.engine.Engine
import com.github.oinsio.gnomish.domain.engine.EnginePorts
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ModelUsage
import com.github.oinsio.gnomish.domain.engine.PendingBounds
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TokenUsage
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.Verdict
import com.github.oinsio.gnomish.domain.engine.fake.CheckRouting
import com.github.oinsio.gnomish.domain.engine.fake.FakeWorkspace
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedCheckRounds
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedExecutor
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualSleeper
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.port.AttemptDelivery
import com.github.oinsio.gnomish.domain.engine.port.RoundIdentity
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskProbe
import com.github.oinsio.gnomish.domain.engine.port.VerifyChainEnd
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.DecisionsSection
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * NFR-O1 of add-decision-arbiter (design D17 as amended at task 8.3): the engine's NeedsDecision
 * transition driven through the real {@link Engine} with the real {@link LoggingEventListener} as the
 * run's listener, so the consult's timeline line is read where production writes it — one INFO line
 * per consult on the live path, none for a request no arbiter is asked about, and none when a pickup
 * continues from a recorded consult.
 */
class ArbiterConsultLineSpec extends Specification {

    static final TaskContext CONTEXT = new TaskContext('TASK-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), [])
    static final DecisionsSection DECISIONS =
    new DecisionsSection(new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'opus', [:]), 'rules.md', 3, DecisionScope.TASK)
    static final ExecutorUsage CONSULT_USAGE = new ExecutorUsage(null, [], ['opus': new ModelUsage(new TokenUsage(120, 30, 0, 0), null)])
    static final ToolTrace TRACE = new ToolTrace(new AttemptKey('TASK-1', 'plan', 0), [])

    LogCaptureSupport logs = LogCaptureSupport.attach(LoggingEventListener, Level.DEBUG)
    def executor = new ScriptedExecutor()
    def builtinRunner = new ScriptedCheckRounds()
    def persistence = new InMemoryAttemptPersistence()
    def clock = new VirtualClock(Instant.parse('2026-12-06T10:00:00Z'))
    def arbiter = new KillableArbiter(CONTEXT, persistence)

    def cleanup() {
        logs.detach()
    }

    // Scenario: pipeline/decision-arbiter / A consult leaves one log line
    def "NFR-O1: a consult that ends #kind leaves one INFO line naming the task, stage, round, verdict, author and request"() {
        given:
        executor.scripted << asks()
        if (kind == 'decided') {
            executor.scripted << completed()
            builtinRunner.scripted << new Verdict.Pass(null, [])
        }
        arbiter.outcomes << outcome

        when:
        run(StartStates.at('plan'), DECISIONS)

        then:
        def lines = logs.list.findAll {
            it.formattedMessage.startsWith('arbiter consulted: ')
        }
        lines.size() == 1
        lines[0].level == Level.INFO
        lines[0].formattedMessage == "arbiter consulted: task=TASK-1, stage=plan, round=0, verdict=${kind}, author=claude," +
                ' request=Keep the old endpoint?'

        where:
        kind | outcome
        'decided' | decided()
        'cannot-decide' | new ConsultOutcome.CannotDecide(UntrustedText.agent('no rule covers it'), CONSULT_USAGE, [])
        'cannot-consult' | new ConsultOutcome.CannotConsult(UntrustedText.factory('transport error'), ExecutorUsage.none(), [])
    }

    def "NFR-O1: a request on a stage with no arbiter is no consult and writes no line"() {
        given:
        executor.scripted << asks()

        when:
        run(StartStates.at('plan'), null)

        then:
        arbiter.consults == 0
        consultLines().isEmpty()
    }

    // Scenario: pipeline/decision-arbiter / A resumed consult writes no second line
    def "NFR-O1: a pickup that continues from a recorded consult writes no consult line again"() {
        given: 'the live run consulted, logged its one line and was killed at the decision commit'
        executor.scripted << asks()
        arbiter.outcomes << decided()
        arbiter.killOnRecord = true
        try {
            run(StartStates.at('plan'), DECISIONS)
            assert false: 'the live run was not killed at the decision append'
        } catch (KillableArbiter.Kill ignored) {
            // the kill: the asking round is committed, the decision is not
        }
        assert persistence.entries.size() == 1
        assert consultLines().size() == 1
        def frozen = persistence.entries.last().state
        arbiter.killOnRecord = false
        executor.scripted << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])

        when: 'the pickup continues from the record'
        def outcome = run(frozen, DECISIONS)

        then: 'the recorded decision was acted on, and the consult left no second line'
        outcome instanceof TaskOutcome.Completed
        arbiter.recorded == 1
        consultLines().size() == 1
    }

    private List<String> consultLines() {
        logs.list.findAll {
            it.formattedMessage.startsWith('arbiter consulted: ')
        }.collect {
            it.formattedMessage
        }
    }

    private TaskOutcome run(TaskState state, DecisionsSection decisions) {
        def stage = new StageDefinition('plan', 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [
            VerifyChecks.builtin('files_exist', [:])
        ], new AutonomyLimits(5), AdvancementMode.AUTO, false, decisions)
        def ports = new EnginePorts(CheckRouting.of(executor, builtinRunner, new ScriptedCheckRounds(), new ScriptedCheckRounds()),
                new LoggingEventListener(), persistence, VirtualTimeEquipment.on(clock, new VirtualSleeper(clock)),
                AttemptDelivery.assumedDelivered(), DescribedExecutors.none(), RoundIdentity.inPlace(), PendingBounds.DEFAULTS,
                VerifyChainEnd.unscoped(), RuntimeDiskProbe.noRuntime(), arbiter)
        new Engine().run(new PipelineDefinition('1', new AutonomyLimits(5), [stage]), CONTEXT, state, new FakeWorkspace(), ports)
    }

    private static ExecutionResult completed() {
        ExecutionResult.completed(ExecutorUsage.none(), TRACE, [])
    }

    private static ExecutionResult asks() {
        ExecutionResult.decisionNeeded(UntrustedText.agent('Keep the old endpoint?'),
                [
                    UntrustedText.agent('keep it'),
                    UntrustedText.agent('remove it')
                ], ExecutorUsage.none(), TRACE, [])
    }

    private static ConsultOutcome.Decided decided() {
        new ConsultOutcome.Decided(new ConsultOption.Gnome(UntrustedText.agent('keep it')), UntrustedText.agent('rule 1'), CONSULT_USAGE, [])
    }
}
