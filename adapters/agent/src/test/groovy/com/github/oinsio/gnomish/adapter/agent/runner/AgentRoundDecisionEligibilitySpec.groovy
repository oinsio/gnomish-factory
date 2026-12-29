package com.github.oinsio.gnomish.adapter.agent.runner

import com.github.oinsio.gnomish.adapter.agent.program.ProgramResultMapping
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.Engine
import com.github.oinsio.gnomish.domain.engine.EnginePorts
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.Verdict
import com.github.oinsio.gnomish.domain.engine.fake.CheckRouting
import com.github.oinsio.gnomish.domain.engine.fake.FakeWorkspace
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedCheckRounds
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedExecutor
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualSleeper
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.port.RoundIdentity
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.DecisionsSection
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.executorcontract.FailureClass
import com.github.oinsio.gnomish.executorcontract.Role
import com.github.oinsio.gnomish.executorcontract.Status
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

/**
 * Consult eligibility (FR3, design D6 of add-decision-arbiter): only a {@code DecisionNeeded} stop
 * built from a valid {@code decision-request} answer reaches the consult. The answer file goes
 * through the real agent round ({@link AgentRoundRunner} with {@link FakeDialect}, the one answer
 * read and {@code AnswerOutcome.ofAgent}), the one {@link ProgramResultMapping} onto the engine's
 * shape, and the real {@link Engine} on a stage that declares a {@code decisions:} section. A valid
 * request ends the stage in the {@code DecisionNeeded} stop the consult takes, its question and
 * options verbatim; an answer that is not a valid answer is FR20's {@code failed/quality} result
 * with one finding naming the validation error, an attempt burned like any quality failure, and
 * never a decision request, a stop, or a park.
 */
@Timeout(60)
class AgentRoundDecisionEligibilitySpec extends Specification {

    static final TaskContext CONTEXT = new TaskContext('TASK-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), [])

    @TempDir
    Path workspace

    @TempDir
    Path stderrParent

    RunnerFixture fixture
    def executor = new ScriptedExecutor()
    def builtinRunner = new ScriptedCheckRounds()
    def persistence = new InMemoryAttemptPersistence()
    def clock = new VirtualClock()

    def setup() {
        fixture = new RunnerFixture(workspace: workspace, stderrParent: stderrParent)
    }

    // Scenario: executor/agent-executor / Well-formed request qualifies for consult
    def "FR3, D6: a valid decision-request answer ends the stage in the DecisionNeeded stop, its question and two options verbatim, burning no attempt"() {
        given: 'the gnome answers with a question and two options'
        def result = transform('{"kind":"decision-request","question":"Which database?","options":["postgres","sqlite"]}')

        expect: 'the round completed with the answer the contract read'
        result.status() == Status.COMPLETED

        when: 'the mapped round runs on an arbiter-enabled stage'
        def mapped = toEngine(result, 0)
        executor.scripted << mapped
        def outcome = run(2)

        then: 'the engine sees the request as the contract validated it'
        mapped.answer() == new ExecutionResult.DecisionRequest(UntrustedText.agent('Which database?'), [
            UntrustedText.agent('postgres'),
            UntrustedText.agent('sqlite')
        ])

        and: 'the stage ends in the DecisionNeeded stop the consult receives, no attempt burned'
        def state = outcome.finalState()
        state.attemptsUsed() == 0
        state.attempts()*.result() == [
            AttemptRecord.Result.DECISION_NEEDED
        ]
        def stop = state.attempts()[0].stop() as Stop.DecisionNeeded
        stop.question().raw() == 'Which database?'
        stop.options().gnome()*.raw() == ['postgres', 'sqlite']

        and: 'with no arbiter wired, the request is the escalation a human answers'
        outcome instanceof TaskOutcome.Escalated
        (outcome.report() as EscalationReport.DecisionNeeded).options().gnome()*.raw() == ['postgres', 'sqlite']
        builtinRunner.calls.isEmpty()
    }

    // Scenario: executor/agent-executor / Malformed request is a quality failure, never a consult or a park
    def "FR3, D6: #what at the answer path is failed/quality with one finding naming the validation error, never a stop or a park"() {
        when: 'the round runs over what the gnome wrote'
        def result = transform(written)

        then: 'FR20: a quality failure naming the validation error, with no answer'
        result.status() == Status.FAILED
        result.failureClass() == FailureClass.QUALITY
        result.reason().raw().startsWith("agent executor 'fake': " + cause)
        result.reason().raw().contains(names)
        result.answer() == null

        when: 'the mapped round runs on an arbiter-enabled stage, its next round completing and passing'
        def mapped = toEngine(result, 0)
        executor.scripted << mapped
        executor.scripted << ExecutionResult.completed(ExecutorUsage.none(), trace(1), [])
        builtinRunner.scripted << new Verdict.Pass(null, [])
        def outcome = run(2)

        then: 'the engine takes no decision request from it, only one finding'
        mapped.answer() == null
        (mapped.status() as ExecutionResult.Failed).findings()*.message() == [result.reason().raw()]

        and: 'the round burned one attempt as a quality failure, with no stop'
        def first = persistence.entries[0].state
        first.attemptsUsed() == 1
        first.attempts()*.result() == [
            AttemptRecord.Result.QUALITY_FAILURE
        ]
        first.attempts()[0].stop() == Stop.none()
        first.attempts()[0].checkResults().size() == 1
        (first.attempts()[0].checkResults()[0].verdict() as Verdict.Fail).findings()*.message() == [result.reason().raw()]

        and: 'no task parked: the next round was a stage round, and the stage passed'
        outcome instanceof TaskOutcome.Completed
        !outcome.finalState().attempts().any {
            it.result() == AttemptRecord.Result.DECISION_NEEDED
        }
        executor.requests*.attempt() == [0, 1]
        executor.requests.every { it.check() == null }

        where:
        what | written || cause | names
        'free text without options' | 'Which database should I use? Postgres or sqlite, you pick.' || 'wrote a malformed answer file: ' | 'Which database should I use?'
        'a decision request with no options' | '{"kind":"decision-request","question":"Which database?","options":[]}' || 'wrote an answer file that is no valid answer: ' | 'decision-request.options holds 0 items; at least 2 are required'
        'a decision request with one option' | '{"kind":"decision-request","question":"Which database?","options":["postgres"]}' || 'wrote an answer file that is no valid answer: ' | 'decision-request.options holds 1 items; at least 2 are required'
    }

    private def transform(String written) {
        fixture.start(RunnerFixture.request(Role.TRANSFORM), RunnerFixture.exited(0, 'done\n'), { Path answer, Path err ->
            Files.writeString(answer, written)
        })
    }

    private static ExecutionResult toEngine(def result, int round) {
        ProgramResultMapping.toEngine(RunnerFixture.NAME, Role.TRANSFORM, new AttemptKey('TASK-1', 'build', round), result, [], [])
    }

    private static ToolTrace trace(int round) {
        new ToolTrace(new AttemptKey('TASK-1', 'build', round), [])
    }

    /** A stage that declares a {@code decisions:} section: the arbiter tier is configured. */
    private static StageDefinition arbiterStage(int attemptLimit) {
        new StageDefinition('build', 'purpose', [], [],
        new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [
            VerifyChecks.builtin('files_exist', [:])
        ], new AutonomyLimits(attemptLimit), AdvancementMode.AUTO, false,
        new DecisionsSection(new StageDefinition.Executor(ExecutorType.API, 'model', [:]), 'decision-rules.md',
        DecisionsSection.DEFAULT_MAX_DECISIONS, DecisionScope.TASK))
    }

    private TaskOutcome run(int attemptLimit) {
        def ports = new EnginePorts(CheckRouting.of(executor, builtinRunner, new ScriptedCheckRounds(), new ScriptedCheckRounds()),
                new RecordingEventListener(), persistence, VirtualTimeEquipment.on(clock, new VirtualSleeper(clock)),
                RoundIdentity.inPlace())
        new Engine().run(new PipelineDefinition('1', new AutonomyLimits(5), [arbiterStage(attemptLimit)]),
        CONTEXT, StartStates.at('build'), new FakeWorkspace(), ports)
    }
}
