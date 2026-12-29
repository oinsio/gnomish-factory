package com.github.oinsio.gnomish.adapter.git.state

import com.github.oinsio.gnomish.domain.engine.EntryReason
import com.github.oinsio.gnomish.domain.engine.EscalationKind
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.MismatchCause
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.domain.engine.fake.SignalFindings
import com.github.oinsio.gnomish.domain.engine.fake.SignalledVisits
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
        !json.contains('goneRule')

        when:
        TaskEscalationMapper.fromDto(mapper.readValue('{"type":"pipelineMismatch"}', EscalationReportDto), [])

        then:
        def e = thrown(NullPointerException)
        e.message.contains('neither staleStage nor executorVersion')
    }

    // FR15 of add-signal-transitions: the cause is written alone, and read back only whole
    def "a mismatch whose rule is gone names the stage and the signal, and no other cause"() {
        given:
        def mapper = TaskStateJson.mapper()

        expect: 'compared as trees: this contract writes its discriminator beside the record\'s own type (see TaskOutcomeDto)'
        mapper.readTree(mapper.writeValueAsString(TaskEscalationMapper.toDto(new EscalationReport.PipelineMismatch(
                        new MismatchCause.RuleGone(new RuleRef('review', new Signal('revise')))), []))) ==
                mapper.readTree('{"type":"pipelineMismatch","goneRule":{"stage":"review","signal":"revise"}}')
    }

    // FR15 of add-signal-transitions: a rule the document does not record whole fails closed, naming the field
    def "a mismatch whose gone rule is #rule is refused as a malformed task.json naming #field"() {
        when:
        TaskEscalationMapper.fromDto(TaskStateJson.mapper().readValue('{"type":"pipelineMismatch","goneRule":' + rule + '}', EscalationReportDto), [])

        then:
        def e = thrown(MalformedStateFileException)
        e.message == 'task.json: ' + field + detail

        where:
        rule | field | detail
        '{"signal":"revise"}' | 'pipelineMismatch.goneRule.stage' | ' is missing'
        '{"stage":"review"}' | 'pipelineMismatch.goneRule.signal' | ' is missing'
        '{"stage":"review","signal":"Revise"}' | 'pipelineMismatch.goneRule.signal' | NO_SIGNAL_NAME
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
        '{"number":5,"openedBy":"signalled","reason":{"stage":"review","signal":"revise","source":"arbiter"},"decision":1}]}')
    }

    // FR7 of add-signal-transitions: a stopped transition with no transition keeps an empty list
    def "a stopped transition with no transition round-trips an empty list"() {
        given:
        def mapper = TaskStateJson.mapper()
        def report = stopped(EscalationReport.TransitionStopped.Reason.RULE_LIMIT, [])

        when:
        def json = mapper.writeValueAsString(TaskEscalationMapper.toDto(report, []))

        then:
        json.contains('"transitions":[]')
        !json.contains('findings')
        TaskEscalationMapper.fromDto(mapper.readValue(json, EscalationReportDto), []) == report
    }

    // FR14 of add-signal-transitions: the findings are written as state.json writes a signal's
    def "a stop for no progress records the findings that repeat, each with its level, its texts and its fingerprint"() {
        given:
        def mapper = TaskStateJson.mapper()
        def report = new EscalationReport.TransitionStopped(REVISE, EscalationReport.TransitionStopped.Reason.NO_PROGRESS, 3, [], SignalFindings.TWO)

        when:
        def json = mapper.writeValueAsString(TaskEscalationMapper.toDto(report, []))

        then:
        mapper.readTree(json).get('findings') == mapper.readTree('[' +
                '{"level":"error","finding":{"message":"load may answer null","location":"src/Foo.java:12","details":"seen when the cache is cold"},"fingerprint":"' +
                SignalFindings.BLOCKING.fingerprint().get().value() + '"},' +
                '{"level":"note","finding":{"message":"the changelog is not updated","location":null,"details":null}}]')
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
        'with a rule signal outside the grammar' | '{"type":"transitionStopped","rule":{"stage":"review","signal":"Revise"},"reason":"ruleLimit","limit":2,"transitions":[]}' || 'transitionStopped.rule.signal' | NO_SIGNAL_NAME
        'with a transition\'s signal outside the grammar' | '{"type":"transitionStopped","rule":{"stage":"review","signal":"revise"},"reason":"ruleLimit","limit":2,"transitions":[' + BAD_SIGNAL + ']}' || 'transitionStopped.transitions[0].reason.signal' | NO_SIGNAL_NAME
        'with no reason' | '{"type":"transitionStopped","rule":{"stage":"review","signal":"revise"},"limit":2,"transitions":[]}' || 'transitionStopped.reason' | ' is missing'
        'with an unknown reason' | '{"type":"transitionStopped","rule":{"stage":"review","signal":"revise"},"reason":"RULE_LIMIT","limit":2,"transitions":[]}' || 'transitionStopped.reason' | ' names no reason'
        'with no transitions' | '{"type":"transitionStopped","rule":{"stage":"review","signal":"revise"},"reason":"ruleLimit","limit":2}' || 'transitionStopped.transitions' | ' is missing'
        'with no progress and no findings' | NO_PROGRESS + '}' || 'transitionStopped' | FINDINGS_MUST_BE + 'present, got the reason noProgress'
        'with findings beside a spent limit' | NO_PROGRESS.replace('noProgress', 'ruleLimit') + ',"findings":[' + FINDING + ']}' || 'transitionStopped' | FINDINGS_MUST_BE + 'empty, got the reason ruleLimit'
        'with a broken finding' | NO_PROGRESS + ',"findings":[{"finding":{"message":"m"}}]}' || 'transitionStopped.findings[0].level' | ' is missing'
        'with an unsignalled visit' | '{"type":"transitionStopped","rule":{"stage":"review","signal":"revise"},"reason":"ruleLimit","limit":2,"transitions":[' + UNSIGNALLED + ']}' || 'transitionStopped.transitions[0]' | ' is not a visit a signal opened'
        'with an unknown source' | '{"type":"transitionStopped","rule":{"stage":"review","signal":"revise"},"reason":"ruleLimit","limit":2,"transitions":[' + SIGNALLED_OK + ',' + BAD_SOURCE + ']}' || 'transitionStopped.transitions[1].reason.source' | ' names no signal source'
    }

    // FR12 of add-signal-transitions: a transition of the report names the decision that gave its signal, as a state's visit does
    def "a stopped transition's visit records the number of the decision that gave its signal"() {
        given:
        def report = stopped(EscalationReport.TransitionStopped.Reason.RULE_LIMIT, [
            signalled(2, SignalSource.STAGE),
            SignalledVisits.opened(4, REVISE, SignalSource.ARBITER, 3)
        ])

        when:
        def json = TaskStateJson.mapper().writeValueAsString(TaskEscalationMapper.toDto(report, []))

        then:
        json.contains('"transitions":[' + SIGNALLED_OK + ',' + BY_ARBITER.replace('}}', '},"decision":3}') + ']')
        TaskEscalationMapper.fromDto(TaskStateJson.mapper().readValue(json, EscalationReportDto), []) == report
    }

    // Scenario: git/git-task-persistence / A reason of an arbiter with no decision number is a read error
    def "a stopped transition whose visit #shape is refused as a malformed task.json naming the visit and the decision"() {
        when:
        TaskEscalationMapper.fromDto(TaskStateJson.mapper().readValue(
                        '{"type":"transitionStopped","rule":{"stage":"review","signal":"revise"},"reason":"ruleLimit","limit":2,"transitions":[' + visit + ']}',
                        EscalationReportDto), [])

        then:
        def e = thrown(MalformedStateFileException)
        e.message.startsWith("task.json: transitionStopped.transitions[0] is not a recorded visit: StageVisit.decision must be ${rule}")

        where:
        shape | visit || rule
        'names the arbiter and no decision' | BY_ARBITER || 'present'
        'names a decision beside a round\'s own signal' | SIGNALLED_OK.replace('}}', '},"decision":1}') || 'absent'
    }

    private static final String BY_ARBITER = '{"number":4,"openedBy":"signalled","reason":{"stage":"review","signal":"revise","source":"arbiter"}}'
    private static final String NO_PROGRESS = '{"type":"transitionStopped","rule":{"stage":"review","signal":"revise"},"reason":"noProgress","limit":3,"transitions":[]'
    private static final String FINDING = '{"level":"error","finding":{"message":"m"}}'
    private static final String FINDINGS_MUST_BE = ' is not a recorded stop: EscalationReport.TransitionStopped.findings must be '
    private static final String UNSIGNALLED = '{"number":2,"openedBy":"advanced"}'
    private static final String SIGNALLED_OK = '{"number":2,"openedBy":"signalled","reason":{"stage":"review","signal":"revise","source":"stage"}}'
    private static final String BAD_SIGNAL = '{"number":2,"openedBy":"signalled","reason":{"stage":"review","signal":"revise it","source":"stage"}}'
    private static final String NO_SIGNAL_NAME = ' is not a signal name; a signal name consists of lowercase letters, digits and hyphens, ' +
    'begins with a letter or a digit and is at most 64 characters long'
    private static final String BAD_SOURCE = '{"number":3,"openedBy":"signalled","reason":{"stage":"review","signal":"revise","source":"gnome"}}'

    private static final RuleRef REVISE = new RuleRef('review', new Signal('revise'))

    private static EscalationReport.TransitionStopped stopped(
            EscalationReport.TransitionStopped.Reason reason, List<StageVisit> transitions) {
        new EscalationReport.TransitionStopped(REVISE, reason, 4, transitions,
                reason == EscalationReport.TransitionStopped.Reason.NO_PROGRESS ? [SignalFindings.BLOCKING] : [])
    }

    private static StageVisit signalled(int number, SignalSource source) {
        SignalledVisits.opened(number, REVISE, source)
    }
}
