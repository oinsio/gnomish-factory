package com.github.oinsio.gnomish.adapter.git.state

import com.fasterxml.jackson.databind.node.ObjectNode
import com.github.oinsio.gnomish.domain.engine.*
import com.github.oinsio.gnomish.domain.engine.fake.SignalledVisits
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * The {@code decision} a recorded visit names (design D13 as amended, D16 of add-signal-transitions):
 * the number of the task's decision that gave the signal, written beside the reason of the visit and
 * of every transition in {@code transitions.sinceHumanAct}, omitted when a round gave the signal. A
 * document that holds the source without the number, or the number without the source, is refused
 * with an error naming the file and the field.
 *
 * <p>The transitions of a stopped transition's report in {@code task.json} have the same form and are
 * covered in {@code TaskEscalationMapperSpec}.
 *
 * <p>Implements FR12, NFR-R3 of add-signal-transitions (task 7.6b).
 */
class StateVisitDecisionWireSpec extends Specification {

    private static final RuleRef REVISION = new RuleRef('review', new Signal('needs-revision'))
    private static final String REASON = '"reason":{"stage":"review","signal":"needs-revision","source":'

    private static TaskState at(StageVisit visit, List<StageVisit> transitions = []) {
        new TaskState(new Position.AtStage('implement'), visit, 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0,
        TransitionCounts.recorded(transitions, 4), Optional.empty(), Optional.empty())
    }

    private static String write(TaskState state) {
        TaskStateJson.mapper().writeValueAsString(StateJsonMapper.toDto(state))
    }

    private static TaskState read(String json) {
        StateJsonMapper.fromDto(StateJsonMapper.readDto(UntrustedText.branchDocument(json)))
    }

    private static ObjectNode tree(String json) {
        TaskStateJson.mapper().readTree(json) as ObjectNode
    }

    private static TaskState readEdited(TaskState state, Closure edit) {
        def json = tree(write(state))
        edit(json)
        read(TaskStateJson.mapper().writeValueAsString(json))
    }

    // Scenario: git/git-task-persistence / The decision number round-trips
    def "a visit the task's third decision opened, its signal from the #word, reads back with the number 3"() {
        given:
        def visit = SignalledVisits.opened(5, REVISION, source, 3)
        def state = at(visit, [visit])

        when:
        def written = write(state)

        then: 'the visit and the transition the counts keep name the decision'
        def form = '{"number":5,"openedBy":"signalled",' + REASON + '"' + word + '"},"decision":3}'
        tree(written).get('visit').toString() == form
        tree(written).get('transitions').get('sinceHumanAct').toString() == '[' + form + ']'

        and:
        read(written) == state
        read(written).visit().decision() == OptionalInt.of(3)

        where:
        source | word
        SignalSource.HUMAN | 'human'
        SignalSource.ARBITER | 'arbiter'
    }

    // Scenario: git/git-task-persistence / A returned visit keeps the decision number
    def "a visit opened #word writes the number of the visit before it beside the kept reason"() {
        given:
        def state = at(SignalledVisits.opened(5, REVISION, SignalSource.ARBITER, 2).next(opening))

        when:
        def written = write(state)

        then:
        tree(written).get('visit').toString() == '{"number":6,"openedBy":"' + word + '",' + REASON + '"arbiter"},"decision":2}'
        read(written) == state

        where:
        opening | word
        VisitOpening.RESUMED | 'resumed'
        VisitOpening.DECIDED | 'decided'
    }

    def "a visit whose signal no decision gave writes no number: #what"() {
        when:
        def written = write(at(visit))

        then:
        !tree(written).get('visit').has('decision')
        read(written).visit().decision() == OptionalInt.empty()

        where:
        what | visit
        'a round\'s own signal' | SignalledVisits.opened(5, REVISION, SignalSource.STAGE)
        'no signal at all' | new StageVisit(5, VisitOpening.ADVANCED)
    }

    // Scenario: git/git-task-persistence / A reason of an arbiter with no decision number is a read error
    def "#shape is a malformed state file naming #field and the decision"() {
        given:
        def visit = SignalledVisits.opened(5, REVISION, source, 1)

        when:
        readEdited(at(visit, [visit])) { ObjectNode json ->
            edit(locate(json) as ObjectNode)
        }

        then:
        def e = thrown(MalformedStateFileException)
        e.message.startsWith("state.json: ${field} is not a recorded visit: StageVisit.decision must be ${rule}")

        where:
        [
            shape,
            source,
            edit,
            rule,
            field,
            locate
        ] << [
            [
                [
                    'an arbiter\'s reason with no number',
                    SignalSource.ARBITER,
                    { ObjectNode it -> it.remove('decision') },
                    'present'
                ],
                [
                    'a human\'s reason with no number',
                    SignalSource.HUMAN,
                    { ObjectNode it -> it.remove('decision') },
                    'present'
                ],
                [
                    'a number beside a round\'s own signal',
                    SignalSource.STAGE,
                    { ObjectNode it -> it.put('decision', 1) },
                    'absent'
                ],
                [
                    'a number that counts from zero',
                    SignalSource.HUMAN,
                    { ObjectNode it -> it.put('decision', 0) },
                    'positive, got 0'
                ],
            ],
            [
                [
                    'visit',
                    { ObjectNode it -> it.get('visit') }
                ],
                [
                    'transitions.sinceHumanAct[0]',
                    { ObjectNode it ->
                        it.get('transitions').get('sinceHumanAct').get(0)
                    }
                ],
            ]
        ].combinations().collect { it[0] + it[1] }
    }

    def "a number on a visit with no reason is a malformed state file"() {
        when:
        readEdited(at(new StageVisit(5, VisitOpening.ADVANCED))) { ObjectNode json ->
            (json.get('visit') as ObjectNode).put('decision', 1)
        }

        then:
        def e = thrown(MalformedStateFileException)
        e.message.startsWith('state.json: visit is not a recorded visit: StageVisit.decision must be absent')
    }

    // No gate holds a decision's signal, so the approval would owe a number nobody recorded
    // Scenario: git/git-task-persistence / A pending signal of a decision's source is a read error
    def "a pending signal of the source '#word' is a malformed state file naming its source"() {
        given:
        def state = new TaskState(new Position.AwaitingApproval('review'), new StageVisit(5, VisitOpening.ADVANCED), 0, [], UsageSnapshot.EMPTY,
        ExecutorVersions.none(), [], 0, TransitionCounts.none(), Optional.of(new PendingSignal(REVISION.signal(), SignalSource.STAGE, [])), Optional.empty())

        when:
        readEdited(state) { ObjectNode json ->
            (json.get('pendingSignal') as ObjectNode).put('source', word)
        }

        then:
        def e = thrown(MalformedStateFileException)
        e.message.startsWith('state.json: pendingSignal is not a recorded pending signal: PendingSignal.source must be stage')

        where:
        word << ['arbiter', 'human']
    }
}
