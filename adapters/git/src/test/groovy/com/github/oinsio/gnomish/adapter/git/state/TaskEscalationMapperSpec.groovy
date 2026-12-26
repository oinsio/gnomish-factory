package com.github.oinsio.gnomish.adapter.git.state

import com.github.oinsio.gnomish.domain.engine.EntryReason
import com.github.oinsio.gnomish.domain.engine.EscalationKind
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.MismatchCause
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.status.StatusReportReferenceFixture
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * The {@code task.json} escalation vocabulary round-trips (testing.md, wire-vocabulary rule): one
 * sample per {@link EscalationReport} kind — the status-report corpus's samples, so both wire
 * contracts are pinned over the same reports — written to its DTO, through JSON, and read back
 * equal; the sample set is checked against the sealed permits, never a hand-listed subset.
 *
 * <p>FR7 of define-executor-contract; FR3, FR4 of add-git-workflow; FR7 of add-signal-transitions.
 */
class TaskEscalationMapperSpec extends Specification {

    // FR7: a new kind without a sample fails here
    def "the samples cover every EscalationReport kind"() {
        expect:
        StatusReportReferenceFixture.referenceEscalations()*.class as Set == EscalationReport.permittedSubclasses as Set
    }

    // FR13 of define-executor-contract: a new mismatch cause without a sample fails here
    def "the samples cover every PipelineMismatch cause"() {
        expect:
        StatusReportReferenceFixture.referenceEscalations()
                .findAll { it instanceof EscalationReport.PipelineMismatch }
                .collect {
                    (it as EscalationReport.PipelineMismatch).cause().class
                } as Set == MismatchCause.permittedSubclasses as Set
    }

    // FR13 of define-executor-contract: a stale-stage report keeps its bytes; a report naming no cause fails closed
    def "a stale-stage mismatch omits the executor cause, and a mismatch naming neither cause is refused"() {
        given:
        def mapper = TaskStateJson.mapper()

        when:
        def json = mapper.writeValueAsString(TaskEscalationMapper.toDto(new EscalationReport.PipelineMismatch(
                        new MismatchCause.StaleStage(UntrustedText.branchDocument('gone'))), []))

        then:
        json.contains('"staleStage":"gone"')
        !json.contains('executorVersion')

        when:
        TaskEscalationMapper.fromDto(mapper.readValue('{"type":"pipelineMismatch"}', EscalationReportDto), [])

        then:
        def e = thrown(NullPointerException)
        e.message.contains('neither staleStage nor executorVersion')
    }

    // FR7: each kind survives domain → DTO → JSON → DTO → domain unchanged
    // Scenario: pipeline/stage-engine / Every escalation kind word survives the wire
    def "#report.class.simpleName round-trips through task.json"() {
        given:
        def mapper = TaskStateJson.mapper()

        when:
        def json = mapper.writeValueAsString(TaskEscalationMapper.toDto(report, []))
        def readBack = TaskEscalationMapper.fromDto(mapper.readValue(json, EscalationReportDto), [])

        then:
        readBack == report

        where:
        report << StatusReportReferenceFixture.referenceEscalations()
    }

    // FR8 of fix-untruthful-operator-reports (D7 as amended, D11 row 3): the state file writes the
    //     owner's word, and its discriminator reads it back as the same kind, for every permitted kind
    // Scenario: pipeline/stage-engine / Every escalation kind word survives the wire
    def "the state file writes each kind's type as EscalationKind.word and reads it back as that kind"() {
        given:
        def mapper = TaskStateJson.mapper()
        def samples = StatusReportReferenceFixture.referenceEscalations()

        expect: 'every permitted kind of EscalationReport is covered'
        samples*.class as Set == EscalationReport.permittedSubclasses as Set

        and:
        samples.each { report ->
            def json = mapper.writeValueAsString(TaskEscalationMapper.toDto(report, []))
            assert mapper.readTree(json).get('type').asText() == EscalationKind.word(report)
            assert TaskEscalationMapper.fromDto(mapper.readValue(json, EscalationReportDto), []).class == report.class
        }
    }

    // FR7 of add-signal-transitions: a kind word no build wrote is refused, naming the document
    // Scenario: pipeline/stage-engine / Every escalation kind word survives the wire
    def "an unknown escalation kind word in task.json is a read error naming task.json"() {
        given:
        def json = """
        {
          "version": 2,
          "taskId": "task-1",
          "title": "t",
          "body": "b",
          "createdAt": "2026-07-18T09:00:00Z",
          "baseCommit": "abc123",
          "decisions": [],
          "outcome": null,
          "lastEscalation": {"type": "transitionHalted", "limit": 2}
        }
        """

        when:
        TaskJsonMapper.readDto(UntrustedText.branchDocument(json))

        then:
        def e = thrown(UnparsedStateFileException)
        e.message.startsWith('task.json: ')
        e.cause.message.contains('transitionHalted')
        e.cause.message.contains('lastEscalation')
    }

    // FR7 of add-signal-transitions: every reason word of a stopped transition survives task.json
    def "a stopped transition for #reason round-trips through task.json"() {
        given:
        def mapper = TaskStateJson.mapper()
        def report = stopped(reason, [
            signalled(3, SignalSource.HUMAN)
        ])

        when:
        def json = mapper.writeValueAsString(TaskEscalationMapper.toDto(report, []))

        then:
        mapper.readTree(json).get('reason').asText() == reason.wire()
        TaskEscalationMapper.fromDto(mapper.readValue(json, EscalationReportDto), []) == report

        where:
        reason << EscalationReport.TransitionStopped.Reason.values()
    }

    // FR7 of add-signal-transitions: the report is written whole, each transition as state.json writes a visit
    def "a stopped transition is written with its rule, reason, limit and each transition's visit"() {
        given:
        def report = stopped(EscalationReport.TransitionStopped.Reason.TASK_LIMIT, [
            signalled(2, SignalSource.STAGE),
            signalled(5, SignalSource.ARBITER)
        ])

        def mapper = TaskStateJson.mapper()

        expect: 'compared as trees: this contract writes its discriminator beside the record\'s own type (see TaskOutcomeDto)'
        mapper.readTree(mapper.writeValueAsString(TaskEscalationMapper.toDto(report, []))) == mapper.readTree(
        '{"type":"transitionStopped","rule":{"stage":"review","signal":"revise"},"reason":"taskLimit","limit":4,' +
        '"transitions":[' +
        '{"number":2,"openedBy":"signalled","reason":{"stage":"review","signal":"revise","source":"stage"}},' +
        '{"number":5,"openedBy":"signalled","reason":{"stage":"review","signal":"revise","source":"arbiter"}}]}')
    }

    // FR7 of add-signal-transitions: a stopped transition with no transition keeps an empty list
    def "a stopped transition with no transition round-trips an empty list"() {
        given:
        def mapper = TaskStateJson.mapper()
        def report = stopped(EscalationReport.TransitionStopped.Reason.NO_PROGRESS, [])

        when:
        def json = mapper.writeValueAsString(TaskEscalationMapper.toDto(report, []))

        then:
        json.contains('"transitions":[]')
        TaskEscalationMapper.fromDto(mapper.readValue(json, EscalationReportDto), []) == report
    }

    // FR7 of add-signal-transitions: a stopped transition the document does not record whole fails closed, naming the field
    def "a stopped transition #shape is refused as a malformed task.json naming #field"() {
        when:
        TaskEscalationMapper.fromDto(TaskStateJson.mapper().readValue(json, EscalationReportDto), [])

        then:
        def e = thrown(MalformedStateFileException)
        e.message == 'task.json: ' + field + detail

        where:
        shape | json || field | detail
        'with no rule' | '{"type":"transitionStopped","reason":"ruleLimit","limit":2,"transitions":[]}' || 'transitionStopped.rule' | ' is missing'
        'with no rule stage' | '{"type":"transitionStopped","rule":{"signal":"revise"},"reason":"ruleLimit","limit":2,"transitions":[]}' || 'transitionStopped.rule.stage' | ' is missing'
        'with no rule signal' | '{"type":"transitionStopped","rule":{"stage":"review"},"reason":"ruleLimit","limit":2,"transitions":[]}' || 'transitionStopped.rule.signal' | ' is missing'
        'with no reason' | '{"type":"transitionStopped","rule":{"stage":"review","signal":"revise"},"limit":2,"transitions":[]}' || 'transitionStopped.reason' | ' is missing'
        'with an unknown reason' | '{"type":"transitionStopped","rule":{"stage":"review","signal":"revise"},"reason":"RULE_LIMIT","limit":2,"transitions":[]}' || 'transitionStopped.reason' | ' names no reason'
        'with no transitions' | '{"type":"transitionStopped","rule":{"stage":"review","signal":"revise"},"reason":"ruleLimit","limit":2}' || 'transitionStopped.transitions' | ' is missing'
        'with an unsignalled visit' | '{"type":"transitionStopped","rule":{"stage":"review","signal":"revise"},"reason":"ruleLimit","limit":2,"transitions":[' + UNSIGNALLED + ']}' || 'transitionStopped.transitions[0]' | ' is not a visit a signal opened'
        'with an unknown source' | '{"type":"transitionStopped","rule":{"stage":"review","signal":"revise"},"reason":"ruleLimit","limit":2,"transitions":[' + SIGNALLED_OK + ',' + BAD_SOURCE + ']}' || 'transitionStopped.transitions[1].reason.source' | ' names no signal source'
    }

    private static final String UNSIGNALLED = '{"number":2,"openedBy":"advanced"}'
    private static final String SIGNALLED_OK = '{"number":2,"openedBy":"signalled","reason":{"stage":"review","signal":"revise","source":"stage"}}'
    private static final String BAD_SOURCE = '{"number":3,"openedBy":"signalled","reason":{"stage":"review","signal":"revise","source":"gnome"}}'

    private static final RuleRef REVISE = new RuleRef('review', new Signal('revise'))

    private static EscalationReport.TransitionStopped stopped(
            EscalationReport.TransitionStopped.Reason reason, List<StageVisit> transitions) {
        new EscalationReport.TransitionStopped(REVISE, reason, 4, transitions)
    }

    private static StageVisit signalled(int number, SignalSource source) {
        new StageVisit(number, VisitOpening.SIGNALLED, new EntryReason(REVISE, source))
    }
}
