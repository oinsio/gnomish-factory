package com.github.oinsio.gnomish.adapter.git.state

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import com.github.oinsio.gnomish.domain.engine.EntryReason
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.PendingSignal
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.ResultLevel
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TransitionCounts
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.VerdictAnswer
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.domain.engine.fake.SignalFindings
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * The findings of a signal in {@code state.json} (FR12, FR13; design D7, D12 of add-signal-transitions):
 * on the visit the signal opened and on the pending signal of a gate, each with its level and its
 * fingerprint. Omitted when there are none, and a broken entry is an error naming the file and the field.
 */
class StateSignalFindingsWireSpec extends Specification {

    private static final RuleRef RULE = new RuleRef('review', new Signal('needs-revision'))
    private static final EntryReason REASON = new EntryReason(RULE, SignalSource.STAGE)

    private static StageVisit visit(int number, List<VerdictAnswer.Result> findings) {
        new StageVisit(number, VisitOpening.SIGNALLED, Optional.of(REASON), OptionalInt.empty(), findings)
    }

    private static TaskState state(Position position, StageVisit visit, List<StageVisit> taken, Optional<PendingSignal> pending = Optional.empty()) {
        new TaskState(position, visit, 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0,
        TransitionCounts.recorded(taken, taken.size()), pending, Optional.empty())
    }

    /** After one signalled transition with {@code findings}. */
    private static TaskState moved(List<VerdictAnswer.Result> findings) {
        state(new Position.AtStage('implement'), visit(3, findings), [visit(3, findings)])
    }

    /** At a gate that holds the signal with {@code findings}. */
    private static TaskState gated(List<VerdictAnswer.Result> findings) {
        state(new Position.AwaitingApproval('review'), new StageVisit(2, VisitOpening.ADVANCED), [],
        Optional.of(new PendingSignal(RULE.signal(), SignalSource.STAGE, findings)))
    }

    private static ObjectNode tree(TaskState state) {
        TaskStateJson.mapper().valueToTree(StateJsonMapper.toDto(state)) as ObjectNode
    }

    private static TaskState read(JsonNode json) {
        StateJsonMapper.fromDto(StateJsonMapper.readDto(UntrustedText.branchDocument(TaskStateJson.mapper().writeValueAsString(json))))
    }

    // Scenario: git/git-task-persistence / A transition's record round-trips
    def "a state after a signalled transition with two findings reads back with the same counts, rule, source and findings"() {
        given:
        def written = moved(SignalFindings.TWO)

        when:
        def back = read(tree(written))

        then:
        back == written
        back.transitions().ofRule(RULE) == 1
        back.transitions().lifetime() == 1
        back.visit().reason() == Optional.of(REASON)

        and: 'the levels, the texts and the one fingerprint there is'
        back.visit().findings() == SignalFindings.TWO
        back.visit().findings()*.fingerprint()*.isPresent() == [true, false]
    }

    def "the findings are written after the reason, the fingerprint of one that has none omitted"() {
        expect:
        tree(moved(SignalFindings.TWO)).get('visit').toString() ==
                '{"number":3,"openedBy":"signalled","reason":{"stage":"review","signal":"needs-revision","source":"stage"},"findings":[' +
                '{"level":"error","finding":{"message":"load may answer null","location":"src/Foo.java:12","details":"seen when the cache is cold"},' +
                '"fingerprint":"' + SignalFindings.BLOCKING.fingerprint().get().value() + '"},' +
                '{"level":"note","finding":{"message":"the changelog is not updated","location":null,"details":null}}]}'
    }

    // Scenario: git/git-task-persistence / The pending signal rides the passing round's commit
    def "a gate's pending signal carries its findings and reads back"() {
        given:
        def json = tree(gated(SignalFindings.TWO))

        expect:
        json.get('position').get('type').textValue() == 'awaitingApproval'
        json.get('pendingSignal').get('findings').size() == 2
        read(json) == gated(SignalFindings.TWO)
        read(json).pendingSignal().get().findings() == SignalFindings.TWO
    }

    def "a signal with no findings writes no field, and a document without it reads as none"() {
        expect:
        !tree(moved([])).toString().contains('findings')
        !tree(gated([])).toString().contains('findings')
        read(tree(moved([]))).visit().findings() == []
        read(tree(gated([]))).pendingSignal().get().findings() == []
    }

    def "a finding at the level #level reads back at it, in the visit and at the gate"() {
        given:
        def findings = [
            new VerdictAnswer.Result(level, new Finding('m', null, null), Optional.empty())
        ]

        expect:
        tree(moved(findings)).at('/visit/findings/0/level').textValue() == level.wire()
        read(tree(moved(findings))) == moved(findings)
        read(tree(gated(findings))) == gated(findings)

        where:
        level << ResultLevel.values().toList()
    }

    def "#shape is a malformed state file naming the entry at #place"() {
        given:
        def json = tree(state(new Position.AwaitingApproval('review'), visit(3, SignalFindings.TWO), [
            visit(3, SignalFindings.TWO)
        ],
        Optional.of(new PendingSignal(RULE.signal(), SignalSource.STAGE, SignalFindings.TWO))))
        edit(json.at(pointer) as ArrayNode)

        when:
        read(json)

        then:
        def e = thrown(MalformedStateFileException)
        e.message == "state.json: ${place}.findings[1]${problem}"

        where:
        [
            place,
            pointer,
            shape,
            edit,
            problem
        ] << [
            [
                ['visit', '/visit/findings'],
                [
                    'transitions.sinceHumanAct[0]',
                    '/transitions/sinceHumanAct/0/findings'
                ],
                [
                    'pendingSignal',
                    '/pendingSignal/findings'
                ]
            ],
            [
                [
                    'an empty entry',
                    { ArrayNode it ->
                        it.setNull(1)
                    },
                    ' is missing'
                ],
                [
                    'an entry with no level',
                    { ArrayNode it ->
                        (it.get(1) as ObjectNode).remove('level')
                    },
                    '.level is missing'
                ],
                [
                    'an unknown level',
                    { ArrayNode it ->
                        (it.get(1) as ObjectNode).put('level', 'fatal')
                    },
                    '.level names no finding level'
                ],
                [
                    'an entry with no finding',
                    { ArrayNode it ->
                        (it.get(1) as ObjectNode).remove('finding')
                    },
                    '.finding is missing'
                ],
                [
                    'a finding with no message',
                    { ArrayNode it ->
                        (it.get(1).get('finding') as ObjectNode).remove('message')
                    },
                    '.finding.message is missing'
                ],
                [
                    'a finding with a blank message',
                    { ArrayNode it ->
                        (it.get(1).get('finding') as ObjectNode).put('message', ' ')
                    },
                    '.finding.message is blank'
                ],
                [
                    'a fingerprint that is none',
                    { ArrayNode it ->
                        (it.get(1) as ObjectNode).put('fingerprint', 'ABC')
                    },
                    '.fingerprint is not a recorded fingerprint: a fingerprint is 64 lower-case hexadecimal digits'
                ]
            ]
        ].combinations().collect { p, s -> p + s }
    }

    def "findings on a visit no round's signal explains are a malformed state file"() {
        given:
        def json = tree(moved(SignalFindings.TWO))
        (json.get('visit').get('reason') as ObjectNode).put('source', 'human')
        (json.get('visit') as ObjectNode).put('decision', 1)

        when:
        read(json)

        then:
        def e = thrown(MalformedStateFileException)
        e.message == 'state.json: visit is not a recorded visit: StageVisit.findings must be empty on a visit no round\'s signal explains'
    }

    // task.json lists the same visits in the report of a stopped transition
    def "a stopped transition's report in task.json carries the findings of its transitions"() {
        given:
        def report = new EscalationReport.TransitionStopped(RULE, EscalationReport.TransitionStopped.Reason.RULE_LIMIT, 1, [
            visit(3, SignalFindings.TWO)
        ])

        expect:
        TaskEscalationMapper.fromDto(TaskEscalationMapper.toDto(report, []), []) == report
    }
}
