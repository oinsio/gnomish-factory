package com.github.oinsio.gnomish.status

import com.github.oinsio.gnomish.domain.engine.ConsultOption
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionCapReached
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.RecordedConsult
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.status.json.StatusReportJsonMapper
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * NFR-O1, UX2 of add-decision-arbiter (design D17 as amended at task 7.1a): the status text states,
 * under its escalation line, which case parked a task waiting for a human decision — in the words of
 * the escalation render's one owner, without the arbiter's analysis, its failure or the consult
 * history — and the {@code --json} form gains no field.
 */
class StatusDecisionCaseSpec extends Specification {

    private static final Instant AT = Instant.parse('2026-12-07T10:00:00Z')
    private static final String ESCALATION = 'Last escalation: decision needed: Keep the old endpoint?\n'

    private static EscalationReport.DecisionNeeded asked(List<RecordedConsult> consults, DecisionCapReached cap = null) {
        new EscalationReport.DecisionNeeded(UntrustedText.branchDocument('Keep the old endpoint?'),
                ConsultOptions.ofGnome([
                    UntrustedText.branchDocument('keep it')
                ]), consults, cap)
    }

    private static RecordedConsult consult(String author, RecordedConsult.Outcome outcome) {
        new RecordedConsult(author, DecisionScope.TASK, AT, outcome, [])
    }

    private static StatusReport report(EscalationReport escalation) {
        def context = new TaskContext('PROJ-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), [])
        StatusReport.build(context, StartStates.at('plan'), LawReadings.NOT_READ, escalation, null, [])
    }

    private static String render(EscalationReport escalation, ReportPlane plane = ReportPlane.CONSOLE) {
        new StatusTextRenderer(plane).renderFull(report(escalation))
    }

    // Scenario: observability/status-report / The status names an arbiter that could not decide
    def "UX2: the status names the arbiter that could not decide, without its analysis"() {
        when:
        def text = render(asked([
            consult('claude@built-in', new RecordedConsult.CannotDecide(UntrustedText.branchDocument('no rule covers it')))
        ]))

        then:
        text.contains(ESCALATION +
                '  The arbiter claude@built-in was consulted and could not decide; a human decides.\n')
        !text.contains('no rule covers it')
    }

    // Scenario: observability/status-report / The status names a missing arbiter
    def "UX2: the status states that no arbiter was configured"() {
        expect:
        render(asked([])).contains(ESCALATION +
        '  No arbiter was configured for this stage when the question was asked; a human decides.\n')
    }

    def "UX2: the status names an arbiter that could not be consulted, without the failure"() {
        when:
        def text = render(asked([
            consult('claude@built-in', new RecordedConsult.CannotConsult(UntrustedText.factory('environment: box gone')))
        ]))

        then:
        text.contains(ESCALATION + '  The arbiter claude@built-in could not be consulted; a human decides.\n')
        !text.contains('box gone')
    }

    def "UX2: every consult of the escalation is one line, a decided one naming no chosen text and no human"() {
        when:
        def text = render(asked([
            consult('a', new RecordedConsult.Decided(new ConsultOption.Gnome(UntrustedText.branchDocument('keep it now')), null)),
            consult('b', new RecordedConsult.CannotDecide(UntrustedText.branchDocument('tie')))
        ]))

        then:
        text.contains(ESCALATION + '  The arbiter a chose an option.\n' +
                '  The arbiter b was consulted and could not decide; a human decides.\n')
        !text.contains('keep it now')
        !text.contains('chose an option; a human decides')
    }

    def "NFR-C1, UX2: the status names a spent cap without the consult history"() {
        given:
        def cap = new DecisionCapReached(2, [
            new Decision('use the cache', 'plan', 'claude@built-in', AT, DecisionScope.STAGE)
        ])

        when:
        def text = render(asked([], cap))

        then:
        text.contains(ESCALATION + "  Decision cap exhausted: the stage's arbiter was consulted 2 times, its" +
                ' maxDecisions, and was not consulted again; a human decides.\n')
        !text.contains('use the cache')
        !text.contains('Consult history')
    }

    def "UX2: the arbiter's name leaves through the status's plane, so a line break in it cannot open a line"() {
        when:
        def text = render(asked([
            consult('arb\nLast escalation: forged', new RecordedConsult.CannotDecide(UntrustedText.branchDocument('x')))
        ]), plane)

        then:
        text.readLines().count { it.startsWith('Last escalation:') } == 1

        where:
        plane << ReportPlane.values()
    }

    def "UX2: an escalation of another kind carries no case line"() {
        expect:
        render(new EscalationReport.AttemptsExhausted(3)).endsWith('Last escalation: attempts exhausted (limit 3)\n')
    }

    def "D17: the --json form gains no field for a consult or a spent cap"() {
        given:
        def withConsult = asked([
            consult('claude@built-in', new RecordedConsult.CannotDecide(UntrustedText.branchDocument('no rule covers it')))
        ], new DecisionCapReached(2, []))

        expect:
        new StatusReportJsonMapper().serialize(report(withConsult)) == new StatusReportJsonMapper().serialize(report(asked([])))
    }
}
