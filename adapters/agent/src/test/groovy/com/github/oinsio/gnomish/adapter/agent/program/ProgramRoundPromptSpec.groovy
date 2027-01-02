package com.github.oinsio.gnomish.adapter.agent.program

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.oinsio.gnomish.adapter.agent.ExecutorPromptBuilder
import com.github.oinsio.gnomish.adapter.law.PipelineLaw
import com.github.oinsio.gnomish.app.port.agent.RoundEnvironmentSource
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.DecisionBuilder
import com.github.oinsio.gnomish.domain.engine.EntryExplanation
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.HumanAuthor
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.sandbox.environment.HostTaskExecutionEnvironment
import com.github.oinsio.gnomish.subprocess.ProcessLaunch
import com.github.oinsio.gnomish.testfixtures.TestChildEnvironment
import com.github.oinsio.gnomish.testfixtures.standin.StandIn
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * The instructions of a {@code program} executor's {@code transform} request are the round prompt of
 * the one producer, {@link ExecutorPromptBuilder} (D8 of add-decision-arbiter, as amended
 * 2026-12-07): the request a program reads carries the task goal, the control file and the decisions
 * in scope, the decision it asked for included, and no agent dialect's answer instruction. The flow
 * runs real program processes (stand-in presets) through {@link ProgramStageExecutor} in a host
 * environment; the decision is recorded by the domain's own {@link DecisionBuilder}.
 *
 * <p>FR9 of add-decision-arbiter.
 */
class ProgramRoundPromptSpec extends Specification {

    static final String REPLY = 'gradle, it is already in the repository'

    static final PipelineLaw LAW = PipelineLaw.ofContent(['instructions.md': 'Build the widget with care.\n'])

    @TempDir
    Path workspace

    @TempDir
    Path stderrParent

    @TempDir
    Path links

    HostTaskExecutionEnvironment host

    def setup() {
        host = new HostTaskExecutionEnvironment(
                workspace, new VirtualClock(), TestChildEnvironment.hostAllowlist(), ProcessLaunch.grouped())
        host.materialize('gnomish/TASK-7', null)
    }

    def cleanup() {
        host.dispose()
    }

    private ExecutionResult execute(Path program, StageExecutor.Request request) {
        def described = new DescribedProgram(ProgramFixtures.declaration([program.toString()]),
        ProgramFixtures.describe(), ['ACME_API_KEY'])
        // A round always has an answer path, in the host round's scratch area (the round that asks
        //     has its request written there before the close: D13 of add-subscription-limit-gate).
        def round = Mock(RoundEnvironmentSource.Round) {
            environment() >> host
            answerFilePath() >> Path.of(host.scratchRoot(), 'round-answer.json')
        }
        def rounds = Stub(RoundEnvironmentSource) {
            openRound(_) >> round
        }
        new ProgramStageExecutor(new ProgramExecutorFactory(LAW, described, ProgramFixtures.equipment(stderrParent),
                new PendingRuns()), rounds).execute(request)
    }

    private String instructionsReadBy(Path recorded) {
        def answerPath = (StandIn.log(recorded).toFile().text =~ /GNOMISH_ANSWER_FILE=\[([^\]]+)\]/)[0][1] as String
        def request = new String(host.readFile(answerPath + '.request', 1 << 20).get(), StandardCharsets.UTF_8)
        new ObjectMapper().readTree(request).findValue('instructions').asText()
    }

    // Scenario: executor/agent-executor / A program executor is shown the decision it asked for
    def "FR9: the decision a program asked for reaches the next round's request, question, options and reply"() {
        given: 'a program round that asks a decision request through its answer file'
        def asking = execute(StandIn.link(links.resolve('decision'), 'run-as'), ProgramFixtures.round(workspace))
        def asked = asking.answer() as ExecutionResult.DecisionRequest

        and: 'the decision recorded against the park report of that request'
        def report = new EscalationReport.DecisionNeeded(asked.question(), ConsultOptions.ofGnome(asked.options()))
        def decision = DecisionBuilder.answering(RuleFreeLaw.DEFINITION,
                new Position.AtStage('build'), report, [], REPLY, HumanAuthor.OPERATOR, Instant.EPOCH).decision()
        def first = ProgramFixtures.round(workspace)
        def answered = new StageExecutor.Request(first.context().withDecision(decision), first.stage(),
                first.workspace(), 1, [], new EntryExplanation.NoReason())

        when: 'the next round runs a program that keeps the request it read'
        def recorded = StandIn.recording(links, 'run-recorded')
        execute(recorded, answered)
        def instructions = instructionsReadBy(recorded)

        then: 'the program asked what its preset scripts'
        asked.question() == UntrustedText.subprocess('Which build tool?')

        and: "the request's instructions carry the question, its options and the reply"
        instructions.contains("- question: ${asked.question().forConsole()}\n")
        asked.options().every {
            instructions.contains("    * ${it.forConsole()}\n")
        }
        instructions.contains("reply (operator): ${REPLY}\n")

        and: 'they are the one producer\'s round prompt, without an agent dialect\'s answer instruction'
        instructions == new ExecutorPromptBuilder(LAW).build(answered)
    }

    // Scenario: executor/agent-executor / A program executor's instructions carry the task goal and the control file
    def "FR9: a program's transform request carries the task goal and the stage's control file"() {
        given:
        def round = new StageExecutor.Request(
                new TaskContext('TASK-7', UntrustedText.tracker('Fix the widget'), UntrustedText.tracker('It wobbles.'), []),
                ProgramFixtures.stage(), ProgramFixtures.round(workspace).workspace(), 0, [], new EntryExplanation.NoReason())

        when:
        def recorded = StandIn.recording(links, 'run-recorded')
        execute(recorded, round)
        def instructions = instructionsReadBy(recorded)

        then:
        instructions.contains('=== Task goal ===\nFix the widget\nIt wobbles.\n')
        instructions.contains('Build the widget with care.\n')
        instructions == new ExecutorPromptBuilder(LAW).build(round)
    }
}
