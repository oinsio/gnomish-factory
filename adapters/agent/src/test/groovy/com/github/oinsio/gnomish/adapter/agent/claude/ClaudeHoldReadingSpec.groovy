package com.github.oinsio.gnomish.adapter.agent.claude

import com.github.oinsio.gnomish.adapter.agent.fake.FakeAgentScenarioReader
import com.github.oinsio.gnomish.adapter.agent.program.ProgramResultMapping
import com.github.oinsio.gnomish.adapter.agent.runner.ParsedEvents
import com.github.oinsio.gnomish.adapter.agent.runner.RoundStatus
import com.github.oinsio.gnomish.adapter.agent.runner.RunnerFixture
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.Engine
import com.github.oinsio.gnomish.domain.engine.EnginePorts
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.fake.CheckRouting
import com.github.oinsio.gnomish.domain.engine.fake.FakeWorkspace
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedExecutor
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualSleeper
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.port.RoundIdentity
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.executorcontract.ExecutorResult
import com.github.oinsio.gnomish.executorcontract.FailureClass
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.executorcontract.ProviderHold
import com.github.oinsio.gnomish.executorcontract.Role
import com.github.oinsio.gnomish.executorcontract.Status
import com.github.oinsio.gnomish.testfixtures.JudgeChecks
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

/**
 * The Claude dialect's hold reading (FR1, FR2, design D1 of add-subscription-limit-gate): a rejected
 * rate-limit event is a {@code quota} hold carrying the event's reset instant and the scope its limit
 * type names, the billing error category is a {@code credit} hold, and a result line the CLI flagged
 * as an error is a broken round — each judged by the real dialect under the agent round runner over
 * the committed fake-agent scenarios, so the contract result is the one {@code AgentRound} hands on.
 *
 * <p>FR1, FR2, G1 of add-subscription-limit-gate.
 */
@Timeout(60)
class ClaudeHoldReadingSpec extends Specification {

    private static final String INIT = '{"type":"system","subtype":"init","session_id":"s","model":"claude-x"}'

    private static final String LIMIT_SENTENCE = 'You\'ve hit your limit · resets 1pm (Europe/Berlin)'

    @TempDir
    Path workspace

    @TempDir
    Path stderrParent

    def dialect = new ClaudeDialect('claude', UntrustedText.subprocess('2.1.0'), 'api.anthropic.com')

    // Scenario: executor/claude-dialect / A rejected five-hour limit is a quota hold for every model
    def "FR1: a rejected five-hour limit in #scenario is a quota hold until its reset instant, for every model"() {
        when:
        def result = round(stream(scenario))

        then:
        result.status() == Status.FAILED
        result.failureClass() == FailureClass.INFRASTRUCTURE
        result.infrastructureReason() == InfrastructureReason.QUOTA
        result.providerHold() == new ProviderHold(1796990400L, [])
        result.answer() == null

        and: 'the reason names the agent, the refusal and the limit type, and the usage the round reported rides it'
        result.reason().forLog().startsWith("agent executor 'fake': its provider refused the round: ")
        result.reason().forLog().contains('a rejected rate-limit event of the limit type five_hour')
        result.usage().wallMillis() != null

        where:
        scenario << [
            'quota-all-models',
            'quota-no-result-text',
            'quota-then-plain'
        ]
    }

    // Scenario: executor/claude-dialect / A rejected family limit names its family
    def "FR1: a rejected seven_day_opus limit carries the model scope opus"() {
        when:
        def result = round(stream('quota-family'))

        then:
        result.infrastructureReason() == InfrastructureReason.QUOTA
        result.providerHold() == new ProviderHold(1797465600L, ['opus'])
    }

    def "FR1: a family limit with no reset instant still carries its scope"() {
        when:
        def result = round(lines(INIT, rejected(null, 'seven_day_sonnet'), flaggedResult('')))

        then:
        result.infrastructureReason() == InfrastructureReason.QUOTA
        result.providerHold() == new ProviderHold(null, ['sonnet'])
    }

    // Scenario: executor/claude-dialect / An unknown limit type covers every model
    def "FR1: a rejected event whose limit type is #label covers every model"() {
        when:
        def result = round(lines(INIT, rejected(1796990400L, type), flaggedResult('')))

        then:
        result.infrastructureReason() == InfrastructureReason.QUOTA
        result.providerHold() == new ProviderHold(1796990400L, [])

        where:
        label | type
        'absent' | null
        'the plain weekly limit' | 'seven_day'
        'an empty family' | 'seven_day_'
        'a family the contract\'s grammar refuses' | 'seven_day_op us'
        'a family that does not start the type' | 'x_seven_day_opus'
        'another type' | 'overage'
    }

    def "FR1: the scope of a limit type is #scope"() {
        expect:
        RateLimitScope.of(type == null ? null : UntrustedText.agent(type)) == scope

        where:
        type | scope
        null | ModelScope.ALL
        'five_hour' | ModelScope.ALL
        'seven_day_opus' | new ModelScope(['opus'])
        'seven_day_claude-opus.5' | new ModelScope(['claude-opus.5'])
        'seven_day_opus\n' | ModelScope.ALL
    }

    // Scenario: executor/claude-dialect / An allowed rate-limit event is not a hold
    def "FR1: a stream whose only rate-limit event is allowed completes"() {
        given: 'the plain round with an allowed rate-limit event after its init line'
        def plain = stream('plain-round').readLines()
        def allowed = '{"type":"rate_limit_event","rate_limit_info":{"status":"allowed","resetsAt":1796990400,' +
                '"rateLimitType":"five_hour","overageStatus":"rejected"},"session_id":"fake-session-plain-1"}'

        when:
        def result = round(lines(plain[0], allowed, *plain.drop(1)))

        then:
        result.status() == Status.COMPLETED
        result.infrastructureReason() == null
        result.providerHold() == null
    }

    // Scenario: executor/claude-dialect / A rejected event without a reset instant is a hold without a time
    def "FR1: a rejected event with no reset instant is a quota hold with no time"() {
        when:
        def result = round(stream('quota-no-reset'))

        then:
        result.status() == Status.FAILED
        result.failureClass() == FailureClass.INFRASTRUCTURE
        result.infrastructureReason() == InfrastructureReason.QUOTA
        result.providerHold() == null
    }

    def "FR1: a rejected event naming no limit type says so in the reason"() {
        expect:
        (status(INIT, rejected(null, null)) as RoundStatus.ProviderHold).detail().forLog() ==
                'a rejected rate-limit event naming no limit type'
    }

    // Scenario: executor/claude-dialect / A billing error is a credit hold
    def "FR1: the billing error category with no rejected event is a credit hold with no reset instant"() {
        when:
        def result = round(stream('credit-billing'))

        then:
        result.status() == Status.FAILED
        result.failureClass() == FailureClass.INFRASTRUCTURE
        result.infrastructureReason() == InfrastructureReason.CREDIT
        result.providerHold() == null
        result.reason().forLog().contains("its provider refused the round: the stream's error category is billing_error")
    }

    def "FR1: the billing category on the result line alone is a credit hold for every model"() {
        when:
        def held = status(INIT, '{"type":"result","subtype":"success","is_error":true,"error":"billing_error",' +
                '"session_id":"s","result":""}') as RoundStatus.ProviderHold

        then:
        held.reason() == InfrastructureReason.CREDIT
        held.resetsAt() == null
        held.scope() == ModelScope.ALL
    }

    def "FR1: a rejected event outranks the billing category, and the last rejected event decides"() {
        when:
        def held = status(INIT, rejected(100L, 'seven_day_opus'), billingAssistant(), rejected(200L, 'five_hour'),
                flaggedResult('')) as RoundStatus.ProviderHold

        then:
        held.reason() == InfrastructureReason.QUOTA
        held.resetsAt() == Instant.ofEpochSecond(200L)
        held.scope() == ModelScope.ALL
    }

    def "FR1: an error category other than billing is no hold"() {
        expect:
        status(INIT, assistant('rate_limit'), flaggedResult('x')) instanceof RoundStatus.Broken
    }

    // Scenario: executor/claude-dialect / The limit sentence is not parsed
    def "FR1: a final text naming a wall-clock reset, with no rate-limit event, carries no reset instant (#label)"() {
        when:
        def result = round(lines(INIT, assistant(null, LIMIT_SENTENCE), resultLine))

        then:
        result.providerHold() == null
        result.infrastructureReason() != InfrastructureReason.QUOTA
        !(status(INIT, assistant(null, LIMIT_SENTENCE), resultLine) instanceof RoundStatus.ProviderHold)

        where:
        label | resultLine
        'flagged' | flaggedResult(LIMIT_SENTENCE)
        'unflagged' | '{"type":"result","subtype":"success","session_id":"s","result":' + json(LIMIT_SENTENCE) + '}'
    }

    // Scenario: executor/claude-dialect / A success subtype with the error flag is broken
    def "FR2: a success result flagged as an error and carrying a text is broken, and no answer is read from it"() {
        when:
        def result = round(stream('error-flagged-success'))

        then:
        result.status() == Status.FAILED
        result.failureClass() == FailureClass.INFRASTRUCTURE
        result.infrastructureReason() == InfrastructureReason.NO_RESULT
        result.providerHold() == null
        result.answer() == null
        result.reason().forLog().contains(
                'the CLI flagged its result (subtype success) as an error: API Error: 500 Internal server error')
    }

    def "FR2: a flagged result line is broken whatever its subtype (#subtype)"() {
        expect:
        status(INIT, '{"type":"result",' + (subtype == null ? '' : '"subtype":"' + subtype + '",') +
                '"is_error":true,"session_id":"s","result":"r"}') instanceof RoundStatus.Broken

        where:
        subtype << [
            'success',
            null,
            ClaudeAnswer.RETRIES_EXHAUSTED_SUBTYPE,
            ClaudeRoundStatus.MAX_TURNS_SUBTYPE
        ]
    }

    // Scenario: executor/claude-dialect / An error-flagged result burns no stage attempt
    def "FR2: a stage round whose result is flagged as an error escalates without burning an attempt"() {
        given:
        def stageRound = ProgramResultMapping.toEngine(RunnerFixture.NAME, Role.TRANSFORM, new AttemptKey('TASK-1', 'build', 0),
                round(stream('error-flagged-success')), [], [])
        def clock = new VirtualClock()
        def ports = new EnginePorts(
                CheckRouting.of(new ScriptedExecutor([stageRound]), new ScriptedExecutor(), new ScriptedExecutor(),
                new ScriptedExecutor(), new ScriptedExecutor()),
                new RecordingEventListener(), new InMemoryAttemptPersistence(),
                VirtualTimeEquipment.on(clock, new VirtualSleeper(clock)), RoundIdentity.inPlace())

        when:
        def outcome = new Engine().run(new PipelineDefinition('1', new AutonomyLimits(5), [stage()]),
        new TaskContext('TASK-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), []),
        TaskState.atStageStart('build'), new FakeWorkspace(), ports)

        then:
        outcome instanceof TaskOutcome.Escalated
        (outcome as TaskOutcome.Escalated).report() instanceof EscalationReport.CannotExecute
        outcome.finalState().attemptsUsed() == 0
    }

    // Scenario: executor/claude-dialect / An unflagged result is judged as before
    def "FR2: an unflagged success result completes and its answer is judged"() {
        when:
        def result = fixture().start(RunnerFixture.request(Role.VERDICT),
                RunnerFixture.exited(0, ClaudeVerdictRounds.structured('{"passed":true,"findings":["x"]}')))

        then:
        result.status() == Status.COMPLETED
        result.answer() != null
        status(INIT, '{"type":"result","subtype":"success","is_error":false,"session_id":"s","result":"done"}') instanceof RoundStatus.Completed
    }

    private ExecutorResult round(String stdout) {
        fixture().start(RunnerFixture.request(Role.TRANSFORM), RunnerFixture.exited(0, stdout))
    }

    private RunnerFixture fixture() {
        ClaudeVerdictRounds.fixture(workspace, stderrParent)
    }

    private RoundStatus status(String... lines) {
        List<ParsedEvents.Stamped<AgentEvent>> kept = []
        lines.each { line ->
            dialect.parse(line, new ParsedEvents<AgentEvent>(kept)).events().each {
                kept << new ParsedEvents.Stamped<AgentEvent>(Instant.EPOCH, it)
            }
        }
        dialect.status(0, new ParsedEvents<AgentEvent>(kept))
    }

    private static String stream(String scenario) {
        FakeAgentScenarioReader.readerOf(scenario).withCloseable { it.text }
    }

    private static String lines(String... lines) {
        lines.join('\n') + '\n'
    }

    private static String rejected(Long resetsAt, String type) {
        def fields = ['"status":"rejected"']
        if (resetsAt != null) {
            fields << '"resetsAt":' + resetsAt
        }
        if (type != null) {
            fields << '"rateLimitType":' + json(type)
        }
        '{"type":"rate_limit_event","rate_limit_info":{' + fields.join(',') + '},"session_id":"s"}'
    }

    private static String flaggedResult(String text) {
        '{"type":"result","subtype":"success","is_error":true,"session_id":"s","result":' + json(text) + '}'
    }

    private static String billingAssistant() {
        assistant('billing_error')
    }

    private static String assistant(String category, String text = 'synthetic') {
        '{"type":"assistant","session_id":"s","message":{"model":"<synthetic>","content":[{"type":"text","text":' +
                json(text) + '}]}' + (category == null ? '' : ',"error":"' + category + '"') + '}'
    }

    private static String json(String text) {
        new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(text)
    }

    private static StageDefinition stage() {
        new StageDefinition('build', 'purpose', [], [],
        new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [
            JudgeChecks.agent('criteria.md', 'model')
        ], new AutonomyLimits(5), AdvancementMode.AUTO)
    }
}
