package com.github.oinsio.gnomish.adapter.agent.program

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.oinsio.gnomish.domain.engine.ConsultOption
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.ConsultOutcome
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.UsageProvenance
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.executorcontract.Answer
import com.github.oinsio.gnomish.executorcontract.AnswerReading
import com.github.oinsio.gnomish.executorcontract.ExecutorResult
import com.github.oinsio.gnomish.executorcontract.FailureClass
import com.github.oinsio.gnomish.executorcontract.ModelUsage
import com.github.oinsio.gnomish.executorcontract.Status
import com.github.oinsio.gnomish.executorcontract.Usage
import com.github.oinsio.gnomish.pendingkey.PendingKey
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * {@link ConsultResultMapping} (FR4, NFR-R2, NFR-S1 of add-decision-arbiter; design D4): a consult
 * decides only on a {@code completed} result whose {@code select} answer chooses exactly one of the
 * request's options, compared as the briefing renders them (the console exit); a {@code
 * failed/infrastructure} result and a malformed answer, no result on every path, are cannot-consult;
 * every other result kind is cannot-decide with its reason. Every outcome carries the consult's usage.
 */
class ConsultResultMappingSpec extends Specification {

    static final Stop.DecisionNeeded REQUEST = new Stop.DecisionNeeded(
    UntrustedText.agent('Which base?'),
    ConsultOptions.ofGnome([
        UntrustedText.agent('main'),
        UntrustedText.agent('release/1.x')
    ]))

    private static ExecutorResult result(Status status, FailureClass failureClass = null, String reason = null,
            String answer = null, Usage usage = Usage.absent()) {
        new ExecutorResult(status, failureClass, status == Status.PENDING ? new PendingKey('job-1') : null,
                reason == null ? null : UntrustedText.subprocess(reason),
                answer == null ? null : new ObjectMapper().readTree(answer), usage, [])
    }

    private static ConsultOutcome map(ExecutorResult result, Stop.DecisionNeeded request = REQUEST) {
        ConsultResultMapping.toConsult('claude@built-in', request, result, [], [])
    }

    // FR4, D4: a select answer choosing one of the options decides, with the request's own option and the rationale
    def "FR4: a completed select answer choosing an offered option decides it"() {
        when:
        def outcome = map(result(Status.COMPLETED, null, null,
                '{"kind":"select","chosen":"release/1.x","rationale":"The task names the release line."}'))

        then:
        outcome instanceof ConsultOutcome.Decided
        with(outcome as ConsultOutcome.Decided) {
            chosen().wording() == UntrustedText.agent('release/1.x')
            chosen().wording().provenance() == com.github.oinsio.gnomish.untrustedtext.Provenance.AGENT
            rationale() == UntrustedText.subprocess('The task names the release line.')
        }
    }

    // FR4, D4: a select answer without a rationale decides with none
    def "FR4: a decided consult without a rationale carries none"() {
        expect:
        (map(result(Status.COMPLETED, null, null, '{"kind":"select","chosen":"main"}')) as ConsultOutcome.Decided)
                .rationale() == null
    }

    // FR4, D4: the options are compared as the briefing renders them — the console exit
    def "FR4: a choice equal to an option's rendered form decides that option, its own text kept"() {
        given: 'an option carrying a control character, rendered visibly in the briefing'
        def bell = UntrustedText.agent('ring\u0007')
        def request = new Stop.DecisionNeeded(UntrustedText.agent('Which?'), ConsultOptions.ofGnome([
            bell,
            UntrustedText.agent('quiet')
        ]))

        when: 'the consult echoes the rendered form it read'
        def outcome = map(result(Status.COMPLETED, null, null,
                '{"kind":"select","chosen":"' + bell.forConsole() + '"}'), request)

        then:
        (outcome as ConsultOutcome.Decided).chosen().wording().is(bell)
    }

    // Scenario: executor/wire-contract / A signal answer on a verdict or decision request is malformed
    // FR4, NFR-R2, NFR-S1, D4: every other result kind is cannot-decide with its reason; an infrastructure
    // failure and a malformed answer the reader refuses are cannot-consult (D4 as amended 2026-12-07)
    def "FR4: #kind maps to #outcome with reason '#reason'"() {
        when:
        def mapped = map(contract)

        then:
        mapped.class.simpleName == outcome
        mapped.reason().forLog() == reason

        where:
        kind | contract || outcome | reason
        'no answer' | result(Status.COMPLETED) || 'CannotDecide' | "consult executor 'claude@built-in' completed with no answer"
        'a verdict answer' | result(Status.COMPLETED, null, null, '{"kind":"verdict","sarif":{"version":"2.1.0","runs":[]}}') || 'CannotDecide' | "consult executor 'claude@built-in' answered a verdict where a decision was asked"
        'a decision-request answer' | result(Status.COMPLETED, null, null, '{"kind":"decision-request","question":"q","options":["a","b"]}') || 'CannotDecide' | "consult executor 'claude@built-in' asked a question where a decision was asked"
        'a signal answer' | result(Status.COMPLETED, null, null, '{"kind":"signal","name":"approved"}') || 'CannotDecide' | "consult executor 'claude@built-in' gave a signal where a decision was asked"
        'a choice outside' | result(Status.COMPLETED, null, null, '{"kind":"select","chosen":"develop"}') || 'CannotDecide' | "consult executor 'claude@built-in' chose 'develop', which is none of the options the request offered"
        'a prefix of an option' | result(Status.COMPLETED, null, null, '{"kind":"select","chosen":"mai"}') || 'CannotDecide' | "consult executor 'claude@built-in' chose 'mai', which is none of the options the request offered"
        'failed/quality' | result(Status.FAILED, FailureClass.QUALITY, 'options are both wrong') || 'CannotDecide' | 'options are both wrong'
        'failed/limit' | result(Status.FAILED, FailureClass.LIMIT, 'token budget reached') || 'CannotDecide' | 'token budget reached'
        'failed/limit with no reason'| result(Status.FAILED, FailureClass.LIMIT) || 'CannotDecide' | "program executor 'claude@built-in' reported failed/limit with no reason"
        'pending' | result(Status.PENDING) || 'CannotDecide' | "consult executor 'claude@built-in' answered pending, which a consult does not poll"
        'failed/infrastructure' | result(Status.FAILED, FailureClass.INFRASTRUCTURE, 'transport error') || 'CannotConsult' | 'transport error'
        'a malformed answer' | result(Status.COMPLETED, null, null, '{"kind":"vote"}') || 'CannotConsult' | "no-result: program executor 'claude@built-in': completed with a malformed answer: " + malformedReason('{"kind":"vote"}')
        'a malformed select' | result(Status.COMPLETED, null, null, '{"kind":"select","chosen":["main"]}') || 'CannotConsult' | "no-result: program executor 'claude@built-in': completed with a malformed answer: " + malformedReason('{"kind":"select","chosen":["main"]}')
    }

    // FR4, NFR-S1, D4: a choice that renders like more than one distinct option fails closed
    def "FR4: a choice matching more than one distinct option is cannot-decide"() {
        given: 'two distinct options whose console renderings collide'
        def control = UntrustedText.agent('a\u0007')
        def literal = UntrustedText.agent(control.forConsole())
        def request = new Stop.DecisionNeeded(UntrustedText.agent('Which?'), ConsultOptions.ofGnome([control, literal]))

        when:
        def outcome = map(result(Status.COMPLETED, null, null,
                '{"kind":"select","chosen":"' + control.forConsole() + '"}'), request)

        then:
        outcome instanceof ConsultOutcome.CannotDecide
        (outcome as ConsultOutcome.CannotDecide).reason().forLog() ==
                "consult executor 'claude@built-in' chose '${control.forConsole()}', which matches more than one option the request offered"
    }

    // FR4, D4: an option offered twice verbatim is one option, so choosing it decides
    def "FR4: an option the request repeats verbatim is still one option"() {
        given:
        def request = new Stop.DecisionNeeded(UntrustedText.agent('Which?'),
                ConsultOptions.ofGnome([
                    UntrustedText.agent('main'),
                    UntrustedText.agent('main'),
                    UntrustedText.agent('dev')
                ]))

        expect:
        (map(result(Status.COMPLETED, null, null, '{"kind":"select","chosen":"main"}'), request) as ConsultOutcome.Decided)
                .chosen().wording() == UntrustedText.agent('main')
    }

    // NFR-O1, D10: every outcome carries the consult's usage as the engine records it
    def "D10: the consult's usage rides #status's outcome"() {
        given:
        def usage = new Usage(com.github.oinsio.gnomish.executorcontract.UsageProvenance.REPORTED, 1500L,
                ['m-1': new ModelUsage(10, 5, 1, 2, 0.02G)], [])

        when:
        def outcome = map(result(status, failureClass, failureClass == null ? null : 'down', answer, usage))

        then:
        outcome.usage().provenance() == UsageProvenance.REPORTED
        outcome.usage().byModel().keySet() == ['m-1'] as Set
        outcome.usage().wallTime().toMillis() == 1500L

        where:
        status | failureClass | answer
        Status.COMPLETED | null | '{"kind":"select","chosen":"main"}'
        Status.COMPLETED | null | null
        Status.COMPLETED | null | '{"kind":"vote"}'
        Status.FAILED | FailureClass.INFRASTRUCTURE | null
        Status.PENDING | null | null
    }

    // FR20 of fix-egress-denial-channel, D20: every outcome carries the consult's denials as collected, unread
    def "FR20: the consult's denials ride the #kind outcome, oldest try first"() {
        given:
        def first = new Denial(new Finding('egress denied: pypi.org', 'pypi.org', null), new DenialIdentity('start-1', '1'))
        def second = Denial.unidentified(new Finding('egress denied: npmjs.org', null, null))

        when:
        def outcome = ConsultResultMapping.toConsult('claude@built-in', REQUEST, contract, [], [first, second])

        then:
        outcome.class.simpleName == kind
        outcome.denials() == [first, second]

        where:
        kind | contract
        'Decided' | result(Status.COMPLETED, null, null, '{"kind":"select","chosen":"main"}')
        'CannotDecide' | result(Status.COMPLETED)
        'CannotDecide' | result(Status.COMPLETED, null, null, '{"kind":"verdict","sarif":{"version":"2.1.0","runs":[]}}')
        'CannotDecide' | result(Status.COMPLETED, null, null, '{"kind":"decision-request","question":"q","options":["a","b"]}')
        'CannotDecide' | result(Status.COMPLETED, null, null, '{"kind":"select","chosen":"develop"}')
        'CannotDecide' | result(Status.FAILED, FailureClass.QUALITY, 'options are both wrong')
        'CannotDecide' | result(Status.PENDING)
        'CannotConsult' | result(Status.FAILED, FailureClass.INFRASTRUCTURE, 'transport error')
        'CannotConsult' | result(Status.COMPLETED, null, null, '{"kind":"vote"}')
    }

    // FR20, D20: the executor's own result denials are not the consult's: the list is the caller's only
    def "FR20: a consult with no collected denial carries none"() {
        expect:
        map(result(Status.COMPLETED, null, null, '{"kind":"select","chosen":"main"}')).denials().isEmpty()
    }

    private static String malformedReason(String answer) {
        def reading = Answer.read(new ObjectMapper().readTree(answer), { String text ->
            UntrustedText.subprocess(text)
        })
        (reading as AnswerReading.Malformed).reason().excerpt(512)
    }

    private static final ConsultOption.Law REPLAN =
    new ConsultOption.Law(UntrustedText.manifest('Return the plan'), new Signal('plan-invalid'))

    private static Stop.DecisionNeeded withLaw(ConsultOption.Law... options) {
        new Stop.DecisionNeeded(REQUEST.question(), new ConsultOptions(REQUEST.options().gnome(), options as List), null)
    }

    // FR9 of add-signal-transitions, D16: the choice keeps its origin, so the decision knows the signal it gives
    def "FR9 of add-signal-transitions: a choice equal to #whose option decides that option with its origin"() {
        expect:
        (map(result(Status.COMPLETED, null, null, '{"kind":"select","chosen":"' + chosen + '"}'), withLaw(REPLAN)) as ConsultOutcome.Decided)
                .chosen() == option

        where:
        whose | chosen | option
        "a rule's" | 'Return the plan' | REPLAN
        "the gnome's" | 'main' | new ConsultOption.Gnome(UntrustedText.agent('main'))
    }

    // D8 of add-signal-transitions, as amended during task 7.2: the list says which option a text names, the law's first
    def "FR9 of add-signal-transitions: a choice of a text the gnome and the law both offer decides the law's option"() {
        given:
        def repeated = new Stop.DecisionNeeded(REQUEST.question(),
                new ConsultOptions([
                    UntrustedText.agent('Return the plan')
                ] * 2, [REPLAN]), null)

        expect:
        (map(result(Status.COMPLETED, null, null, '{"kind":"select","chosen":"Return the plan"}'), repeated) as ConsultOutcome.Decided)
                .chosen() == REPLAN
    }

    // NFR-S1 of add-signal-transitions: naming the signal is no choice of its option
    def "NFR-S1 of add-signal-transitions: the name of a rule's signal is none of the options"() {
        when:
        def outcome = map(result(Status.COMPLETED, null, null, '{"kind":"select","chosen":"plan-invalid"}'), withLaw(REPLAN))

        then:
        (outcome as ConsultOutcome.CannotDecide).reason().forLog() ==
                "consult executor 'claude@built-in' chose 'plan-invalid', which is none of the options the request offered"
    }

    // NFR-S1 of add-signal-transitions: a choice that names two transitions gives none. The load refuses such a
    //     law (ArbiterOptionRule); a list built by hand still holds it, and fails closed.
    def "NFR-S1 of add-signal-transitions: two rules with one option text make the choice of it cannot-decide"() {
        given:
        def twin = new ConsultOption.Law(UntrustedText.manifest('Return the plan'), new Signal('split-task'))

        when:
        def outcome = map(result(Status.COMPLETED, null, null, '{"kind":"select","chosen":"Return the plan"}'), withLaw(REPLAN, twin))

        then:
        (outcome as ConsultOutcome.CannotDecide).reason().forLog() ==
                "consult executor 'claude@built-in' chose 'Return the plan', which matches more than one option the request offered"
    }
}
