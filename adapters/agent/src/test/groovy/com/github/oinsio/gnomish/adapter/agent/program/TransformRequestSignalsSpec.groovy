package com.github.oinsio.gnomish.adapter.agent.program

import com.fasterxml.jackson.databind.JsonNode
import com.github.oinsio.gnomish.adapter.agent.ExecutorPromptBuilder
import com.github.oinsio.gnomish.adapter.agent.command.CommandExecutorFactory
import com.github.oinsio.gnomish.adapter.agent.command.CommandFixtures
import com.github.oinsio.gnomish.adapter.agent.runner.AgentRunners
import com.github.oinsio.gnomish.adapter.agent.runner.AgentStageRounds
import com.github.oinsio.gnomish.adapter.agent.runner.AnswerForm
import com.github.oinsio.gnomish.adapter.agent.runner.FakeDialect
import com.github.oinsio.gnomish.adapter.agent.runner.StdoutCaps
import com.github.oinsio.gnomish.adapter.law.PipelineLaw
import com.github.oinsio.gnomish.app.describe.ProgramBounds
import com.github.oinsio.gnomish.app.port.agent.AgentProgressListener
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import com.github.oinsio.gnomish.executorcontract.ExecutorContractJson
import com.github.oinsio.gnomish.executorcontract.ExecutorRequest
import java.nio.file.Path
import spock.lang.Specification

/**
 * FR5, NFR-S1 of add-signal-transitions (design D23): every {@code transform} request a stage round
 * sends names, as {@code roleInputs.signals}, the signals the frozen law lets the stage give. The
 * three builders of such a request are covered alike: the agent's, a program's and the command
 * built-in's, whose stage holds rules for a human or the arbiter only (a rule by the stage on a {@code
 * command} stage fails the load, D24), so its request never names a signal. A stage with no such signal sends the request it sent before the field existed, byte for
 * byte.
 */
class TransformRequestSignalsSpec extends Specification {

    static final PipelineLaw LAW = PipelineLaw.ofContent(['instructions.md': 'build it\n'])

    private static TransitionRule rule(String signal, SignalSource... sources) {
        new TransitionRule(new Signal(signal), 'implement', sources as Set, OptionalInt.empty(), Optional.empty())
    }

    private static StageDefinition ruled(StageDefinition stage, List<TransitionRule> rules) {
        new StageDefinition(stage.name(), stage.purpose(), stage.inputs(), stage.outputs(), stage.executor(),
                stage.instructionsRef(), stage.verify(), stage.limits(), stage.advancement(), stage.allowsProtected(),
                stage.decisions(), rules, stage.exit())
    }

    private AgentStageRounds agentRounds() {
        def equipment = ProgramFixtures.equipment(Path.of('.'))
        new AgentStageRounds(new AgentRunners<>('claude', new FakeDialect(), { event -> } as AgentProgressListener,
        equipment, StdoutCaps.DEFAULTS), LAW)
    }

    /** The request the builder {@code executor} names makes for a stage of its own type holding {@code rules}. */
    private ExecutorRequest requestOf(String executor, List<TransitionRule> rules) {
        def stage = ruled(executor == 'command' ? CommandFixtures.stage() : ProgramFixtures.stage('m'), rules)
        StageExecutor.Request round = ProgramFixtures.round(Path.of('.'), stage)
        switch (executor) {
            case 'agent':
                return agentRounds().request(round)
            case 'program':
                return ProgramRequests.of(round, new ExecutorPromptBuilder(LAW),
                ProgramFixtures.declaration(['unused']), ProgramBounds.DEFAULTS)
            default:
                return new CommandExecutorFactory(new VirtualClock(), ProgramBounds.DEFAULTS).request(round)
        }
    }

    private static String written(ExecutorRequest request) {
        ExecutorContractJson.writer().writeValueAsString(request)
    }

    private static List<String> signalsIn(ExecutorRequest request) {
        JsonNode field = ExecutorContractJson.reader().readTree(written(request)).path('roleInputs').path('signals')
        field.collect { it.asText() }
    }

    // Scenario: executor/wire-contract / A request for a stage with rules names its signals
    def "FR5: the #executor stage's request names exactly the signals its rules allow the stage"() {
        expect:
        signalsIn(requestOf(executor, [
            rule('needs-revision', SignalSource.STAGE, SignalSource.HUMAN),
            rule('approved', SignalSource.STAGE)
        ])) == ['needs-revision', 'approved']

        where:
        executor << ['agent', 'program']
    }

    // Scenario: executor/wire-contract / A rule reserved for the arbiter or a human is not offered
    def "NFR-S1: the #executor stage's request does not name a signal only #reserved may give"() {
        expect:
        signalsIn(requestOf(executor, [
            rule('needs-revision', SignalSource.STAGE),
            rule('plan-invalid', reserved)
        ])) == ['needs-revision']

        where:
        [executor, reserved] << [
            ['agent', 'program'],
            [
                SignalSource.HUMAN,
                SignalSource.ARBITER
            ]
        ].combinations()
    }

    def "FR5: the file-answer instruction in the agent's prompt names the same signals as the request's field"() {
        when:
        def request = requestOf('agent', [
            rule('approved', SignalSource.STAGE),
            rule('plan-invalid', SignalSource.HUMAN)
        ])

        then:
        request.roleInputs().instructions().contains(new AnswerForm.AgentFile().instruction(request.roleInputs().signals()))
        request.roleInputs().signals() == ['approved']
    }

    // Scenario: executor/wire-contract / A request for a stage with no rule is unchanged
    def "FR5: the #executor stage's request is byte-identical to the one sent before the field, with #what"() {
        expect:
        written(requestOf(executor, rules)) == before

        where:
        [executor, before, rules] << [
            [
                'agent',
                'program',
                'command'
            ],
            [
                [],
                [
                    rule('plan-invalid', SignalSource.HUMAN)
                ]
            ]
        ].combinations().collect { kind, declared ->
            [kind, BEFORE[kind], declared]
        }
        what = rules.isEmpty() ? 'no rule' : 'a rule only a human may fire'
    }

    /** The three requests as the builders wrote them before the field existed. */
    static final Map<String, String> BEFORE = [
        agent : '{"role":"transform","workspace":{"path":"."},"policy":{"kind":"workspaceWrite"},"roleInputs":{"instructions":"=== Task goal ===\\n' +
        'title\\n' +
        'body\\n' +
        '\\n' +
        '=== Input artifacts ===\\n' +
        '(none)\\n' +
        '\\n' +
        '=== Prior-attempt feedback ===\\n' +
        '(none)\\n' +
        '\\n' +
        '=== Decisions ===\\n' +
        '(none)\\n' +
        '\\n' +
        '=== Control file (instructions.md) ===\\n' +
        'build it\\n' +
        '\\n' +
        '=== Verify plan ===\\n' +
        '(none)\\n' +
        '\\n' +
        '=== Asking a human ===\\n' +
        'If you need a human decision before you can proceed, write a JSON object of the form {\\"kind\\": \\"decision-request\\", \\"question\\": \\"...\\", \\"options\\": [\\"...\\", \\"...\\"]} to the path in the $GNOMISH_ANSWER_FILE environment variable and finish your turn. Leave that file untouched if you do not need to ask anything.\\n' +
        '\\n' +
        '"},"settings":{"model":"m"},"bounds":{"startupReadMillis":30000,"silenceMillis":300000,"overallMillis":1800000},"feedback":[]}',
        program: '{"role":"transform","workspace":{"path":"."},"policy":{"kind":"workspaceWrite"},"roleInputs":{"instructions":"=== Task goal ===\\n' +
        'title\\n' +
        'body\\n' +
        '\\n' +
        '=== Input artifacts ===\\n' +
        '(none)\\n' +
        '\\n' +
        '=== Prior-attempt feedback ===\\n' +
        '(none)\\n' +
        '\\n' +
        '=== Decisions ===\\n' +
        '(none)\\n' +
        '\\n' +
        '=== Control file (instructions.md) ===\\n' +
        'build it\\n' +
        '\\n' +
        '=== Verify plan ===\\n' +
        '(none)\\n' +
        '\\n' +
        '"},"settings":{"model":"m"},"bounds":{"startupReadMillis":30000,"silenceMillis":300000,"overallMillis":1800000},"feedback":[]}',
        command: '{"role":"transform","workspace":{"path":"."},"policy":{"kind":"workspaceWrite"},"roleInputs":{"instructions":"make build"},"settings":{},"bounds":{},"feedback":[]}',
    ]
}
