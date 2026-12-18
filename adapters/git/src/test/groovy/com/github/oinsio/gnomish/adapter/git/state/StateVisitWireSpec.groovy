package com.github.oinsio.gnomish.adapter.git.state

import com.fasterxml.jackson.databind.node.ObjectNode
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.PassPipelines
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * The {@code state.json} stage visit (design D3 of model-task-run-aggregate): the root {@code visit}
 * carries the current visit's {@code number} and its {@code openedBy} word, and each entry of
 * {@code attempts[]} carries the {@code visit} number its round ran in. Every {@link VisitOpening}
 * survives the write and the read, iterated over {@code values()} so a constant mapped on one side
 * only fails here (testing.md, "Every wire vocabulary has a round-trip spec"); an unknown word is a
 * malformed state file naming the field.
 *
 * <p>A state that records no visit ({@link StageVisit#UNRECORDED}) writes no {@code visit} field and
 * a round stamped with no visit (number 0) writes none either, so their documents are the ones
 * written before the fields existed; a document without them reads back the same way. The legacy
 * reading of such a document, the old {@code PASSED} rule, is {@code StateLegacyReadSpec}'s subject.
 *
 * <p>FR1, FR2 of model-task-run-aggregate (task 4.1).
 */
class StateVisitWireSpec extends Specification {

    private static final Instant STARTED_AT = Instant.parse('2026-12-18T10:00:00Z')

    /** The words the state file spells the openings with; the five of the spec, by hand. */
    private static final Map<VisitOpening, String> WORDS = [
        (VisitOpening.STARTED) : 'started',
        (VisitOpening.ADVANCED): 'advanced',
        (VisitOpening.APPROVED): 'approved',
        (VisitOpening.DECIDED) : 'decided',
        (VisitOpening.RESUMED) : 'resumed',
    ]

    private static AttemptRecord round(int n, AttemptRecord.Result result) {
        AttemptRecords.of(n, result, STARTED_AT, [], ExecutorUsage.none(), [], Stop.none())
    }

    /** A state in {@code visit} recording one failed round of it. */
    private static TaskState inVisit(StageVisit visit) {
        new TaskState(new Position.AtStage('implement'), visit, 1,
                [
                    round(0, AttemptRecord.Result.QUALITY_FAILURE).inVisit(visit.number())
                ],
                UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0)
    }

    /** The visit a state carrying {@code opening} is in: the unrecorded one, or visit 3. */
    private static StageVisit visitOpenedBy(VisitOpening opening) {
        opening == VisitOpening.UNRECORDED ? StageVisit.UNRECORDED : new StageVisit(3, opening)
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

    private static String text(ObjectNode tree) {
        TaskStateJson.mapper().writeValueAsString(tree)
    }

    // FR1, D3: no hand-listed subset — every constant comes back equal, the unrecorded one included
    // Scenario: git/git-task-persistence / Every opening word survives the wire
    def "a state whose visit was opened #opening survives the state.json write and read"() {
        given:
        def state = inVisit(visitOpenedBy(opening))

        expect:
        read(write(state)) == state
        read(write(state)).visit().opening() == opening

        where:
        opening << VisitOpening.values().toList()
    }

    // FR1, D3: the five words are the spec's, lower case, beside the number
    // Scenario: git/git-task-persistence / Every opening word survives the wire
    def "the opening #opening is written as the word '#word' beside the visit number"() {
        when:
        def json = tree(write(inVisit(new StageVisit(3, opening))))

        then:
        json.get('visit').get('number').intValue() == 3
        json.get('visit').get('openedBy').textValue() == word

        where:
        opening << WORDS.keySet().toList()
        word = WORDS[opening]
    }

    // FR1: the table above names every opening but the unrecorded one, which is never written
    def "the word table covers every opening a transition can name"() {
        expect:
        WORDS.keySet() + VisitOpening.UNRECORDED == (VisitOpening.values() as Set)
    }

    // FR1, D3: an unknown word is refused as a malformed state file naming the field
    // Scenario: git/git-task-persistence / Every opening word survives the wire
    def "a visit whose openedBy is #token is a malformed state file naming visit.openedBy"() {
        given:
        def json = tree(write(inVisit(new StageVisit(3, VisitOpening.DECIDED))))
        (json.get('visit') as ObjectNode).put('openedBy', token)

        when:
        read(text(json))

        then:
        def e = thrown(MalformedStateFileException)
        e.message == 'state.json: visit.openedBy names no visit opening'

        where:
        token << [
            'merged',
            'Decided',
            'DECIDED',
            'unrecorded',
            ''
        ]
    }

    // D3: a missing word reads as no opening, not as a default one
    def "a visit without openedBy is a malformed state file"() {
        given:
        def json = tree(write(inVisit(new StageVisit(3, VisitOpening.DECIDED))))
        (json.get('visit') as ObjectNode).remove('openedBy')

        when:
        read(text(json))

        then:
        def e = thrown(MalformedStateFileException)
        e.message == 'state.json: visit.openedBy names no visit opening'
    }

    // D1, D3: the number a word sits beside must be a visit's: positive
    def "a visit numbered #number is a malformed state file naming visit"() {
        given:
        def json = tree(write(inVisit(new StageVisit(3, VisitOpening.STARTED))))
        (json.get('visit') as ObjectNode).put('number', number)

        when:
        read(text(json))

        then:
        def e = thrown(MalformedStateFileException)
        e.message.startsWith('state.json: visit is not a recorded visit: ')
        e.message.contains(message)

        where:
        number | message
        0 | 'only the visit numbered 0 is unrecorded'
        -1 | 'must not be negative'
    }

    // D3: a state that records no visit writes no field, and its round no visit either
    def "a state that records no visit writes no visit field, at the root or on its rounds"() {
        when:
        def json = tree(write(inVisit(StageVisit.UNRECORDED)))

        then:
        !json.has('visit')
        !json.get('attempts').get(0).has('visit')
    }

    // D3: a document written before the fields existed reads as no visit and rounds of visit 0
    def "a document without visit fields reads as the unrecorded visit with rounds of visit 0"() {
        given:
        def json = tree(write(inVisit(new StageVisit(2, VisitOpening.DECIDED))))
        json.remove('visit')
        (json.get('attempts').get(0) as ObjectNode).remove('visit')

        when:
        def state = read(text(json))

        then:
        state.visit() == StageVisit.UNRECORDED
        state.attempts()*.visit() == [0]
    }

    // FR2: each round names its visit on the wire, and a round of an earlier visit keeps its number
    // Scenario: git/git-task-persistence / A passing round keeps the number of the visit it ran in
    def "a round passing in visit 3 is written with visit 3 beside the state's visit 4"() {
        given:
        def inThree = new TaskState(new Position.AtStage('plan'), new StageVisit(3, VisitOpening.DECIDED), 0, [],
        UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0)
        def pipeline = PassPipelines.auto('plan', 'implement')
        def passed = inThree.recordPassAndAdvance(round(0, AttemptRecord.Result.PASSED),
                pipeline.findStage('plan'), pipeline, ExecutorVersions.none())

        when:
        def written = write(passed)
        def json = tree(written)

        then: 'the document names both numbers'
        json.get('visit').get('number').intValue() == 4
        json.get('visit').get('openedBy').textValue() == 'advanced'
        json.get('attempts').get(0).get('visit').intValue() == 3

        and: 'and reads them back'
        read(written) == passed
        read(written).visit() == new StageVisit(4, VisitOpening.ADVANCED)
        read(written).attempts()*.visit() == [3]
    }

    // FR2, FR3: a state read off the branch in visit 4 whose every round ran in visit 3 starts the
    // new visit at round zero with no history
    // Scenario: git/git-task-persistence / A run that starts on such a state begins the new visit empty
    def "a state read in visit 4 whose rounds ran in visit 3 starts its visit with no rounds"() {
        given:
        def written = new TaskState(new Position.AtStage('implement'), new StageVisit(4, VisitOpening.ADVANCED), 0,
                [
                    round(0, AttemptRecord.Result.QUALITY_FAILURE).inVisit(3),
                    round(1, AttemptRecord.Result.PASSED).inVisit(3)
                ],
                UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0)

        when:
        def start = read(write(written)).startOfStage()

        then:
        start.visit() == new StageVisit(4, VisitOpening.ADVANCED)
        start.attempts().isEmpty()
        start.attemptsUsed() == 0
    }

    // FR2: a negative round visit on the branch is refused, not read as a visit
    def "a round whose visit is negative is refused on read"() {
        given:
        def json = tree(write(inVisit(new StageVisit(2, VisitOpening.RESUMED))))
        (json.get('attempts').get(0) as ObjectNode).put('visit', -1)

        when:
        read(text(json))

        then:
        thrown(IllegalArgumentException)
    }
}
