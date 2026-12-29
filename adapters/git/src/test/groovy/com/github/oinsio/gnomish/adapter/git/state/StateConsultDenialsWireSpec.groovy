package com.github.oinsio.gnomish.adapter.git.state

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
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * The denials of a recorded consult in {@code state.json} (FR20, NFR-R2 of fix-egress-denial-channel;
 * design D20): the list goes through {@link StateDenialMapper}, the one denial shape of the state
 * file, so it survives the document text with its identities beside every outcome kind; it is written
 * on every consult, possibly empty, as an attempt's list is, apart from the attempt's own list; a
 * document written before it reads it as empty; and the task record's recorded escalation, which
 * shares the consult's wire form, carries it the same way.
 */
class StateConsultDenialsWireSpec extends Specification {

    private static final Instant STARTED = Instant.parse('2026-12-13T09:00:00Z')
    private static final Instant AT = Instant.parse('2026-12-13T09:05:00Z')
    private static final Stop.DecisionNeeded REQUEST = new Stop.DecisionNeeded(UntrustedText.branchDocument('Ship it?'),
    ConsultOptions.ofGnome([
        UntrustedText.branchDocument('yes'),
        UntrustedText.branchDocument('no')
    ]))

    private static final Denial IDENTIFIED = new Denial(
    new Finding('egress denied: paste.example.com:443', 'paste.example.com:443/upload', null),
    new DenialIdentity('0123456789abcdef0123456789abcdef', '7'))
    private static final Denial UNIDENTIFIED = Denial.unidentified(
    new Finding('egress denied: 203.0.113.9:443', null, 'CONNECT refused'))
    private static final Denial ROUND_OWN = Denial.unidentified(new Finding('egress denied: gnome.example:443', null, null))

    private static final Map<Class, RecordedConsult.Outcome> SAMPLES = [
        (RecordedConsult.Decided) : new RecordedConsult.Decided(new ConsultOption.Gnome(UntrustedText.branchDocument('yes')),
        UntrustedText.branchDocument('rule 2 says ship')),
        (RecordedConsult.CannotDecide) : new RecordedConsult.CannotDecide(UntrustedText.branchDocument('no rule covers it')),
        (RecordedConsult.CannotConsult): new RecordedConsult.CannotConsult(UntrustedText.branchDocument('environment: box not created')),
    ]

    private static RecordedConsult consult(RecordedConsult.Outcome outcome, List<Denial> denials) {
        new RecordedConsult('claude@built-in', DecisionScope.TASK, AT, outcome, denials)
    }

    private static TaskState stateWith(Stop stop, List<Denial> roundDenials = []) {
        def record = AttemptRecords.of(0, AttemptRecord.Result.DECISION_NEEDED, STARTED, [], ExecutorUsage.none(), roundDenials, stop)
        new TaskState(new Position.AtStage('implement'), StageVisit.first(), 0, [record], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0)
    }

    private static String write(TaskState state) {
        TaskStateJson.mapper().writeValueAsString(StateJsonMapper.toDto(state))
    }

    private static TaskState read(String json) {
        StateJsonMapper.fromDto(StateJsonMapper.readDto(UntrustedText.branchDocument(json)))
    }

    // FR20: toDto -> JSON text -> fromDto is the identity for a consult's denials, beside every outcome kind
    // Scenario: git/git-task-persistence / A consult's denials persist with its record
    def "a consult's denials survive the state.json write and read beside its #kind.simpleName outcome"() {
        given:
        def state = stateWith(REQUEST.consulted(consult(SAMPLES[kind], [IDENTIFIED, UNIDENTIFIED])), [ROUND_OWN])

        when:
        def back = read(write(state))

        then: 'the consult reads back with its denials, identities included'
        back == state
        (back.attempts()[0].stop() as Stop.DecisionNeeded).consult().denials() == [IDENTIFIED, UNIDENTIFIED]

        and: "the attempt's own list holds the round's denial only"
        back.attempts()[0].denials() == [ROUND_OWN]

        where:
        kind << (RecordedConsult.Outcome.getPermittedSubclasses() as List)
    }

    // FR20, D20: the shape on the wire — the attempt denial shape under the consult, never under the attempt
    def "a consult's denials are written under the consult in the attempt denial shape, and an empty list as []"() {
        when:
        def refused = TaskStateJson.mapper().readTree(write(stateWith(REQUEST.consulted(consult(SAMPLES[RecordedConsult.Decided], [IDENTIFIED])))))
        .get('attempts').get(0)
        def none = TaskStateJson.mapper().readTree(write(stateWith(REQUEST.consulted(consult(SAMPLES[RecordedConsult.CannotDecide], [])))))
        .get('attempts').get(0)

        then:
        refused.get('stop').get('consult').get('denials').toString() ==
                '[{"message":"egress denied: paste.example.com:443","location":"paste.example.com:443/upload",' +
                '"details":null,"identity":{"source":"0123456789abcdef0123456789abcdef","at":"7"}}]'
        refused.get('denials').toString() == '[]'
        none.get('stop').get('consult').get('denials').toString() == '[]'
    }

    // NFR-R2: additive under contract v1 — a consult written before the field existed reads with no denial
    // Scenario: git/git-task-persistence / A state file without consult denials stays readable
    def "a #kind.simpleName consult written without a denials field reads with an empty list"() {
        given:
        def json = write(stateWith(REQUEST.consulted(consult(SAMPLES[kind], []))))
        assert json.contains(',"denials":[]}}')
        def older = json.replace(',"denials":[]}}', '}}')

        when:
        def back = read(older)

        then:
        (back.attempts()[0].stop() as Stop.DecisionNeeded).consult() == consult(SAMPLES[kind], [])

        where:
        kind << (RecordedConsult.Outcome.getPermittedSubclasses() as List)
    }

    // FR20, D20: the task record's recorded escalation shares the consult's one wire form, its list included
    def "a recorded escalation's consult keeps its denials through the task record's mapping"() {
        given:
        def report = new EscalationReport.DecisionNeeded(REQUEST.question(), REQUEST.options(), [
            consult(SAMPLES[RecordedConsult.CannotDecide], [IDENTIFIED])
        ])

        when:
        def json = TaskStateJson.mapper().writeValueAsString(TaskEscalationMapper.toDto(report, []))

        then:
        TaskEscalationMapper.fromDto(TaskStateJson.mapper().readValue(json, EscalationReportDto), []) == report
    }
}
