package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.console.DialogConsole
import com.github.oinsio.gnomish.app.port.console.ConsoleIO
import com.github.oinsio.gnomish.app.port.console.fake.ScriptedConsoleIO
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.ConsultOutcome
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.DescribedExecutors
import com.github.oinsio.gnomish.domain.engine.Engine
import com.github.oinsio.gnomish.domain.engine.EnginePorts
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.PendingBounds
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskRun
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.Verdict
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
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import spock.lang.Specification

/**
 * FR8, FR9 of add-decision-arbiter (design D17, item 4): the text a manual {@code run} ends with lists
 * the task's decisions, with their numbers and authors, at a finish, a checkpoint and an escalation
 * alike — read from the outcome's final context (D15), through the status render's own block, and
 * printed before the stop render so the run still ends with its return path.
 */
class RunTerminalDecisionsSpec extends Specification implements StdoutCaptureFixture {

    private static final TaskContext CONTEXT = new TaskContext('task-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), [])
    private static final TerminalOutcomeRender.ReturnPath RETURN_PATH =
    new TerminalOutcomeRender.ReturnPath(Path.of('/work/clone'), 'task-1')
    private static final Decision DECIDED = new Decision('use the refactor', 'build', 'claude',
    Instant.parse('2026-12-07T10:00:00Z'), DecisionScope.TASK)
    private static final TaskContext DECIDED_CONTEXT = CONTEXT.withDecision(DECIDED)

    private ScriptedConsoleIO io = new ScriptedConsoleIO()
    private RunnerOutcomeLoop loop = new RunnerOutcomeLoop(new Engine(), new DialogConsole(io), liveErrorConsole())

    /** One stage whose gnome asks once, then completes; its arbiter answers through {@link #arbiter}. */
    private static PipelineDefinition arbitered() {
        def decisions = new DecisionsSection(new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'opus', [:]), 'rules.md', 3,
        DecisionScope.TASK)
        new PipelineDefinition('1', new AutonomyLimits(5), [
            new StageDefinition('build', 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
            'instructions.md', [
                VerifyChecks.builtin('files_exist', [:])
            ], new AutonomyLimits(5), AdvancementMode.AUTO, false, decisions)
        ])
    }

    private static ToolTrace trace() {
        new ToolTrace(new AttemptKey('task-1', 'build', 0), [])
    }

    /**
     * An arbiter that chooses the request's first option, its decision applied to the run the
     * persistence holds through {@link InMemoryTaskRun} (design D23 of model-task-run-aggregate).
     */
    private static DecisionRound arbiter(InMemoryAttemptPersistence persistence) {
        def run = new InMemoryTaskRun(CONTEXT, persistence)
        new DecisionRound() {
                    @Override
                    ConsultOutcome consult(StageExecutor.Request round, Stop.DecisionNeeded request) {
                        new ConsultOutcome.Decided(request.options().all().first(), UntrustedText.agent('rule 1 covers it'), ExecutorUsage.none(), [])
                    }

                    @Override
                    TaskRun record(String taskId, Decision decision, PipelineDefinition definition) {
                        run.record(taskId, decision, definition)
                    }
                }
    }

    private static EnginePorts ports(ScriptedExecutor executor, ScriptedCheckRounds checks) {
        def clock = new VirtualClock(Instant.parse('2026-12-07T09:00:00Z'))
        def persistence = new InMemoryAttemptPersistence()
        new EnginePorts(CheckRouting.of(executor, checks, new ScriptedCheckRounds(), new ScriptedCheckRounds()),
                new RecordingEventListener(), persistence,
                VirtualTimeEquipment.on(clock, new VirtualSleeper(clock)), AttemptDelivery.assumedDelivered(),
                DescribedExecutors.none(), RoundIdentity.inPlace(), PendingBounds.DEFAULTS, VerifyChainEnd.unscoped(),
                RuntimeDiskProbe.noRuntime(), arbiter(persistence))
    }

    // Scenario: observability/status-report / A decision made in a manual run is on its terminal text
    def "FR8, FR9: the arbiter's decision made during a run that finishes is listed with its number and author"() {
        given: 'a task with no decision whose gnome asks once and then completes'
        def executor = new ScriptedExecutor()
        executor.scripted << ExecutionResult.decisionNeeded(UntrustedText.agent('Refactor or patch?'),
                [
                    UntrustedText.agent('refactor'),
                    UntrustedText.agent('patch')
                ], ExecutorUsage.none(), trace(), [])
        executor.scripted << ExecutionResult.completed(ExecutorUsage.none(), trace(), [])
        def checks = new ScriptedCheckRounds([new Verdict.Pass(null, [])])

        when:
        def outcome = loop.run(arbitered(), CONTEXT, StartStates.at('build'), new FakeWorkspace(),
                ports(executor, checks), RETURN_PATH)

        then: 'the run finished'
        outcome instanceof TaskOutcome.Completed

        and: 'its terminal text lists the arbiter\'s decision under its number and author'
        def text = io.printed.join('')
        text.contains('Decisions:\n  - #1 (by claude) [stage: build]\n    refactor')
    }

    def "D17: a checkpoint's terminal text lists the decisions before the checkpoint line and ends with the return path"() {
        given:
        def outcome = new TaskOutcome.Paused(StartStates.at('deploy'), DECIDED_CONTEXT, 'build')

        when:
        loop.dispatch(RuleFreeLaw.DEFINITION, outcome, RETURN_PATH)

        then:
        io.printed == [
            'Decisions:\n  - #1 (by claude) [stage: build]\n    use the refactor\n'
            + TerminalOutcomeRender.paused('build', RuleFreeLaw.DEFINITION, RETURN_PATH) + ConsoleIO.LINE_END
        ]
    }

    def "D17: an escalation's terminal text lists the decisions before the report and ends with the return path"() {
        given:
        def report = new EscalationReport.AttemptsExhausted(3)
        def outcome = new TaskOutcome.Escalated(StartStates.at('build'), DECIDED_CONTEXT, report)

        when:
        loop.dispatch(RuleFreeLaw.DEFINITION, outcome, RETURN_PATH)

        then:
        io.printed == [
            'Decisions:\n  - #1 (by claude) [stage: build]\n    use the refactor\n'
            + TerminalOutcomeRender.escalated(report, new Position.AtStage('build'), RuleFreeLaw.DEFINITION, RETURN_PATH) + ConsoleIO.LINE_END
        ]
    }

    def "D17: a resume refused for want of a decision restates the question after the task's decisions"() {
        given:
        def asked = new EscalationReport.DecisionNeeded(UntrustedText.agent('which database?'), ConsultOptions.ofGnome([
            UntrustedText.agent('postgres')
        ]))
        def resume = new EscalationResume(new DialogConsole(io), Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), RETURN_PATH)
        def escalated = new TaskOutcome.Escalated(StartStates.at('build'), DECIDED_CONTEXT, asked)

        when:
        resume.resume(RunRepositoryDouble.escalated(escalated), escalated, null, RuleFreeLaw.DEFINITION)

        then:
        thrown(DecisionRequiredException)
        io.printed == [
            'Decisions:\n  - #1 (by claude) [stage: build]\n    use the refactor\n'
            + TerminalOutcomeRender.escalated(asked, new Position.AtStage('build'), RuleFreeLaw.DEFINITION, RETURN_PATH) + ConsoleIO.LINE_END
        ]
    }

    def "D17: the terminal text of a task with no decision carries no Decisions block"() {
        expect:
        TerminalOutcomeRender.withDecisions([], 'stop') == 'stop'
    }
}
