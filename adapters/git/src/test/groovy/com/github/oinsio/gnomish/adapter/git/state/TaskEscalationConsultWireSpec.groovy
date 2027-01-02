package com.github.oinsio.gnomish.adapter.git.state

import com.github.oinsio.gnomish.domain.engine.ConsultOption
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionCapReached
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.RecordedConsult
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * The recorded escalation of a decision request is the report whole (NFR-O1, UX2 of
 * add-decision-arbiter; design D17 as amended at task 7.1a): the consults of every outcome kind and
 * a spent cap survive {@code task.json}'s write and read, the cap naming its decisions by number in the
 * document's decision list (D17 as amended at task 7.1b), iterated over the sealed outcome type so a
 * kind mapped on one side only fails here (testing.md, "Every wire vocabulary has a round-trip spec");
 * a consult is written in the one wire form a round's stop writes it in; a request with neither keeps
 * its bytes, and a document written before they existed reads as a request with no consult and no
 * spent cap.
 */
class TaskEscalationConsultWireSpec extends Specification {

    private static final Instant AT = Instant.parse('2026-12-07T10:15:30.123Z')
    private static final UntrustedText QUESTION = UntrustedText.branchDocument('Ship it?')
    private static final List<UntrustedText> OPTIONS = [
        UntrustedText.branchDocument('yes'),
        UntrustedText.branchDocument('no')
    ]

    /** Each outcome kind with its texts, as the branch document carries them. */
    private static final Map<Class, RecordedConsult.Outcome> SAMPLES = [
        (RecordedConsult.Decided) : new RecordedConsult.Decided(new ConsultOption.Gnome(UntrustedText.branchDocument('yes')),
        UntrustedText.branchDocument('rule 2 says ship')),
        (RecordedConsult.CannotDecide) : new RecordedConsult.CannotDecide(UntrustedText.branchDocument('no rule covers it')),
        (RecordedConsult.CannotConsult): new RecordedConsult.CannotConsult(UntrustedText.branchDocument('environment: box not created')),
    ]

    private static RecordedConsult consult(RecordedConsult.Outcome outcome, DecisionScope scope = DecisionScope.TASK) {
        new RecordedConsult('claude@built-in', scope, AT, outcome, [])
    }

    private static String write(EscalationReport report, List<Decision> decisions = []) {
        TaskStateJson.mapper().writeValueAsString(TaskEscalationMapper.toDto(report, decisions))
    }

    private static EscalationReport read(String json, List<Decision> decisions = []) {
        TaskEscalationMapper.fromDto(TaskStateJson.mapper().readValue(json, EscalationReportDto), decisions)
    }

    private static final Decision HUMAN = new Decision('keep the endpoint', 'plan', 'tracker', AT, null, DecisionScope.TASK, null)
    private static final Decision CACHE = new Decision('use the cache', 'plan', 'claude@built-in', AT, DecisionScope.STAGE)
    private static final Decision OVERRULING = new Decision('drop the cache', 'plan', 'claude@built-in',
    AT.plusSeconds(60), null, DecisionScope.TASK, 2)

    private static EscalationReport.DecisionNeeded capped(List<Decision> decided) {
        new EscalationReport.DecisionNeeded(QUESTION, ConsultOptions.ofGnome(OPTIONS), [], new DecisionCapReached(2, decided))
    }

    def "NFR-O1: the samples cover every recorded consult outcome kind"() {
        expect:
        SAMPLES.keySet() == RecordedConsult.Outcome.permittedSubclasses as Set
    }

    // Scenario: git/git-task-persistence / A parked decision request keeps its consult
    def "NFR-O1, UX2: a decision request with a #kind.simpleName consult scoped #scope round-trips through task.json"() {
        given:
        def report = new EscalationReport.DecisionNeeded(QUESTION, ConsultOptions.ofGnome(OPTIONS), [consult(SAMPLES[kind], scope)])

        expect:
        read(write(report)) == report

        where:
        [kind, scope] << [
            SAMPLES.keySet(),
            DecisionScope.values()
        ].combinations()
    }

    def "NFR-O1: every consult of a request is kept, oldest first"() {
        given:
        def consults = SAMPLES.values().collect { consult(it) }
        def report = new EscalationReport.DecisionNeeded(QUESTION, ConsultOptions.ofGnome(OPTIONS), consults)

        expect:
        (read(write(report)) as EscalationReport.DecisionNeeded).consults() == consults
    }

    // Scenario: git/git-task-persistence / A spent cap names its decisions by number
    def "UX2, NFR-C1: a spent cap names #decided.size() decisions by number and reads back the records the list holds"() {
        given:
        def decisions = [HUMAN, CACHE, OVERRULING]

        when:
        def json = write(capped(decided), decisions)

        then: 'the cap carries numbers, never a copy of a record'
        TaskStateJson.mapper().readTree(json).get('capReached').get('decided').collect {
            it.asInt()
        } == numbers
        !json.contains('use the cache')

        and: 'it reads back the same records, the superseding link included'
        read(json, decisions) == capped(decided)

        where:
        decided || numbers
        [] || []
        [CACHE] || [2]
        [CACHE, OVERRULING] || [2, 3]
    }

    def "D17: two equal decisions in the cap take two numbers, in the list's order"() {
        given:
        def decisions = [CACHE, HUMAN, CACHE]

        when:
        def json = write(capped([CACHE, CACHE]), decisions)

        then:
        TaskStateJson.mapper().readTree(json).get('capReached').get('decided').collect {
            it.asInt()
        } == [1, 3]
        read(json, decisions) == capped([CACHE, CACHE])
    }

    def "D17: a cap record the document's list does not hold has no number and is left out"() {
        when:
        def json = write(capped([OVERRULING, CACHE]), [CACHE])

        then:
        TaskStateJson.mapper().readTree(json).get('capReached').get('decided').collect {
            it.asInt()
        } == [1]
    }

    // Scenario: git/git-task-persistence / A cap number without a record is left out
    def "NFR-C1: a cap number #number naming no record of the list is left out, and the record reads"() {
        when:
        def read = read('{"type":"decisionNeeded","question":"Ship it?","options":["yes","no"],'
                + '"capReached":{"maxDecisions":2,"decided":[' + number + ',2]}}', [HUMAN, CACHE])

        then:
        read == capped([CACHE])

        where:
        number << [0, -1, 3]
    }

    def "NFR-C1: the last number of the list names its last record"() {
        expect:
        read('{"type":"decisionNeeded","question":"Ship it?","options":["yes","no"],'
                + '"capReached":{"maxDecisions":2,"decided":[1,3]}}', [HUMAN, CACHE, OVERRULING]) ==
                capped([HUMAN, OVERRULING])
    }

    def "D17: a consult is written in the one wire form a round's stop writes it in"() {
        given:
        def recorded = consult(SAMPLES[RecordedConsult.CannotDecide])
        def mapper = TaskStateJson.mapper()

        when:
        def node = mapper.readTree(write(new EscalationReport.DecisionNeeded(QUESTION, ConsultOptions.ofGnome(OPTIONS), [recorded])))

        then:
        node.get('consults').size() == 1
        node.get('consults').get(0) == mapper.valueToTree(StateConsultMapper.toDto(recorded))
    }

    def "NFR-O1: a request no arbiter was asked about writes neither member, keeping its bytes"() {
        when:
        def json = write(new EscalationReport.DecisionNeeded(QUESTION, ConsultOptions.ofGnome(OPTIONS)))

        then:
        json.endsWith('"question":"Ship it?","options":["yes","no"]}')
        !json.contains('consults')
        !json.contains('capReached')
    }

    // Scenario: git/git-task-persistence / A recorded escalation without a consult reads as before
    def "NFR-O1: a decision request written before the consult existed reads with no consult and no spent cap"() {
        when:
        def report = read('{"type":"decisionNeeded","question":"Ship it?","options":["yes","no"]}') as EscalationReport.DecisionNeeded

        then:
        report == new EscalationReport.DecisionNeeded(QUESTION, ConsultOptions.ofGnome(OPTIONS))
        report.consults().isEmpty()
        report.capReached() == null
    }

    def "NFR-C1: a spent cap whose decision list is absent reads as a cap with no decision"() {
        expect:
        read('{"type":"decisionNeeded","question":"Ship it?","options":["yes"],"capReached":{"maxDecisions":3}}') ==
                new EscalationReport.DecisionNeeded(QUESTION, ConsultOptions.ofGnome([OPTIONS[0]]), [], new DecisionCapReached(3, []))
    }
}
