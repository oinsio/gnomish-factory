package com.github.oinsio.gnomish.status

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.ConsultOption
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedConsult
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.status.json.FindingDto
import com.github.oinsio.gnomish.status.json.StatusReportJsonMapper
import com.github.oinsio.gnomish.status.json.StopDto
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * FR22, UX7 of fix-egress-denial-channel (design D20): a consult's denials are shown with the
 * decision request the consult answered — the attempt's {@code decisionNeeded} stop in the JSON,
 * the decision-needed round in the text — apart from the round's own denials and without their
 * identities; a consult refused nothing shows no section in either render.
 */
class StatusConsultDenialsSpec extends Specification {

    private static final Instant STARTED = Instant.parse('2026-07-16T14:35:10Z')

    private static final Finding CONSULT_DENIAL = new Finding(
    'egress denied: pypi.org:443', 'pypi.org:443/simple', 'kind=http method=GET')

    private static final Finding ROUND_DENIAL = new Finding(
    'egress denied: mirror.example.org:443', 'mirror.example.org:443/x', 'kind=http method=GET')

    private static RecordedConsult consult(RecordedConsult.Outcome outcome, List<Denial> denials) {
        new RecordedConsult('claude@built-in', DecisionScope.TASK, STARTED, outcome, denials)
    }

    private static RecordedConsult cannotDecide(List<Denial> denials) {
        consult(new RecordedConsult.CannotDecide(UntrustedText.agent('no rule covers it')), denials)
    }

    private static Stop asked(RecordedConsult consult) {
        new Stop.DecisionNeeded(UntrustedText.agent('Which approach?'), ConsultOptions.ofGnome([
            UntrustedText.agent('A'),
            UntrustedText.agent('B')
        ]), consult)
    }

    private static StatusReport report(Stop stop, List<Denial> roundDenials, EscalationReport escalation = null) {
        def round = AttemptRecords.of(0, AttemptRecord.Result.DECISION_NEEDED, STARTED, [],
        ExecutorUsage.none(), roundDenials, stop)
        def state = StartStates.inFirstVisit(new Position.AtStage('implement'), 0, [round], UsageSnapshot.EMPTY, ExecutorVersions.none())
        def context = new TaskContext('t-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), [])
        StatusReport.build(context, state, LawReadings.NOT_READ, escalation, null, [])
    }

    private static Map document(StatusReport report) {
        new ObjectMapper().readValue(new StatusReportJsonMapper().serialize(report), Map)
    }

    private static Denial identified(Finding finding) {
        new Denial(finding, new DenialIdentity('guard-start-9', '3'))
    }

    // Scenario: observability/status-report / A consult's denial is shown with its decision request
    def "FR22: the JSON carries a consult's denial on the decision request, without its identity, apart from the round's"() {
        given:
        def refused = report(asked(cannotDecide([identified(CONSULT_DENIAL)])), [identified(ROUND_DENIAL)])

        when:
        def attempt = document(refused).currentStage.attempts.first()

        then: 'the decision request carries the destination in the finding shape, and nothing more'
        attempt.stop.type == 'decisionNeeded'
        attempt.stop.consultDenials == [
            [message: 'egress denied: pypi.org:443', location: 'pypi.org:443/simple', details: 'kind=http method=GET']
        ]

        and: 'the round keeps its own denial, and only its own'
        attempt.denials*.location == ['mirror.example.org:443/x']

        and: 'no identity reaches the document'
        !new StatusReportJsonMapper().serialize(refused).contains('guard-start-9')
    }

    // FR22: every consult outcome the request recorded carries its denials, whatever the consult answered
    def "FR22: a #outcome.class.simpleName consult carries its denial on the request in the JSON"() {
        expect:
        document(report(asked(consult(outcome, [identified(CONSULT_DENIAL)])), []))
        .currentStage.attempts.first().stop.consultDenials*.location == ['pypi.org:443/simple']

        where:
        outcome << [
            new RecordedConsult.CannotDecide(UntrustedText.agent('no rule covers it')),
            new RecordedConsult.CannotConsult(UntrustedText.factory('environment: box not created')),
            new RecordedConsult.Decided(new ConsultOption.Gnome(UntrustedText.agent('A')), null)
        ]
    }

    // Scenario: observability/status-report / A consult's denial is shown with its decision request
    def "UX7: the text render shows a consult's denial under the decision request, once, apart from the round's"() {
        given: 'a request whose consult could not decide, parked with the escalation it raised'
        def stop = asked(cannotDecide([identified(CONSULT_DENIAL)]))
        def escalation = new EscalationReport.DecisionNeeded(UntrustedText.agent('Which approach?'), ConsultOptions.ofGnome([
            UntrustedText.agent('A'),
            UntrustedText.agent('B')
        ]), [
            cannotDecide([identified(CONSULT_DENIAL)])
        ])

        when:
        def text = new StatusTextRenderer().renderFull(report(stop, [identified(ROUND_DENIAL)], escalation))

        then: 'the consult names its refusal through the one denial line, under the decision-needed round'
        text.contains('  Round 0: decision needed (no checks)\n'
                + '    egress denial: egress denied: mirror.example.org:443 (mirror.example.org:443/x)\n'
                + '    consult: egress denial: egress denied: pypi.org:443 (pypi.org:443/simple)\n')

        and: 'it is printed once, though the escalation carries the same consult, and no identity is printed'
        text.count('pypi.org:443/simple') == 1
        !text.contains('guard-start-9')
    }

    // UX7: the line takes the plane's exit like every denial line
    def "the comment plane shows a consult's denial through the same line"() {
        given:
        def attempt = report(asked(cannotDecide([
            Denial.unidentified(CONSULT_DENIAL)
        ])), []).attempts().first()

        expect:
        DenialLines.ofConsult(attempt, ReportPlane.COMMENT) == [
            'consult: egress denial: egress denied: pypi.org:443 (pypi.org:443/simple)'
        ]
    }

    // Scenario: observability/status-report / A consult refused nothing shows no section
    def "FR22: a consult refused nothing, and a request no consult answered, show no section in either render"() {
        when:
        def built = report(stop, [])
        def attempt = document(built).currentStage.attempts.first()
        def text = new StatusTextRenderer().renderFull(built)

        then: 'the decision request carries no consultDenials field'
        attempt.stop.type == 'decisionNeeded'
        !attempt.stop.containsKey('consultDenials')

        and: 'the text render has no denial line at all'
        !text.contains('egress denial')
        !text.contains('consult:')

        where:
        stop << [
            asked(cannotDecide([])),
            new Stop.DecisionNeeded(UntrustedText.agent('Which approach?'), ConsultOptions.ofGnome([]))
        ]
    }

    // FR22: a stop that is not a decision request has no consult, and no line for one
    def "a round whose stop is not a decision request has no consult lines"() {
        given:
        def round = AttemptRecords.of(0, AttemptRecord.Result.BUDGET_EXHAUSTED, STARTED, [],
        ExecutorUsage.none(), [], new Stop.BudgetExhausted(UntrustedText.agent('token bound reached')))

        expect:
        DenialLines.ofConsult(round, ReportPlane.CONSOLE).isEmpty()
    }

    // FR22: a reader takes an absent field as empty, and a written one back as written
    def "a decision request read without consultDenials reads them as empty, and one with them round-trips"() {
        given:
        def json = new ObjectMapper()

        expect:
        json.readValue('{"type":"decisionNeeded","question":"Q?","options":[]}', StopDto).consultDenials() == []

        and:
        def written = new StopDto.DecisionNeeded('decisionNeeded', 'Q?', ['a'], null, [
            new FindingDto('egress denied: pypi.org:443', 'pypi.org:443/simple', null)
        ])
        json.readValue(json.writeValueAsString(written), StopDto) == written
    }
}
