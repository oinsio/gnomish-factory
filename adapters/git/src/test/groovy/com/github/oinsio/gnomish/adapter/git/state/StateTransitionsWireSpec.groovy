package com.github.oinsio.gnomish.adapter.git.state

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ObjectNode
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.EntryReason
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.PendingSignal
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TransitionCounts
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.PassPipelines
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * The {@code state.json} record of signalled transitions (design D7, D12 of add-signal-transitions;
 * FR6, FR11, NFR-R3): the root {@code transitions} — the count per rule and the task count since the
 * last human act, the lifetime total and the visits those transitions opened —, the {@code reason}
 * of a visit opened {@code signalled} (the rule's stage and signal, and the source word), and the
 * root {@code pendingSignal} of a gate. Each is omitted when there is none, and a document without
 * it reads as zero counts and no pending signal. Every malformed value is refused with an error
 * naming the field.
 *
 * <p>The findings a signal carries (and the fingerprints per rule) join the record with tasks 8.3
 * and 9.1 of add-signal-transitions; the domain carries none yet. Which commits write and remove the
 * pending signal is task 7.4's: here the wire carries it.
 *
 * <p>Implements FR6, FR11, NFR-R3 of add-signal-transitions (task 4.1).
 */
class StateTransitionsWireSpec extends Specification {

    private static final Instant STARTED_AT = Instant.parse('2026-12-26T10:00:00Z')
    private static final AutonomyLimits LIMITS = new AutonomyLimits(3)
    private static final Signal NEEDS_REVISION = new Signal('needs-revision')
    private static final RuleRef REVIEW_REVISION = new RuleRef('review', NEEDS_REVISION)
    private static final RuleRef REVIEW_REPLAN = new RuleRef('review', new Signal('replan'))

    private static StageDefinition stage(String name, List<TransitionRule> rules = []) {
        new StageDefinition(name, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [], LIMITS, AdvancementMode.AUTO, false, null, rules, null)
    }

    /** implement → review; review gives needs-revision back to implement, from any source. */
    private static final PipelineDefinition LAW = new PipelineDefinition('1', LIMITS, [
        stage('implement'),
        stage('review', [
            new TransitionRule(NEEDS_REVISION, 'implement', [
                SignalSource.STAGE,
                SignalSource.ARBITER,
                SignalSource.HUMAN
            ] as Set, null, 'revise')
        ])
    ])

    private static AttemptRecord passed() {
        AttemptRecords.of(0, AttemptRecord.Result.PASSED, STARTED_AT, [], ExecutorUsage.none(), [], Stop.none())
    }

    private static TaskState at(String stageName, StageVisit visit, TransitionCounts counts = TransitionCounts.none()) {
        new TaskState(new Position.AtStage(stageName), visit, 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0, counts)
    }

    /** review signals needs-revision twice, implement passing in between: two transitions of one rule. */
    private static TaskState afterTwoTransitions() {
        def reviewStage = LAW.findStage('review')
        def first = at('review', new StageVisit(2, VisitOpening.ADVANCED))
                .recordSignalledPass(passed(), reviewStage, NEEDS_REVISION, LAW, ExecutorVersions.none())
        def back = first.recordPassAndAdvance(passed(), LAW.findStage('implement'), LAW, ExecutorVersions.none())
        back.recordSignalledPass(passed(), reviewStage, NEEDS_REVISION, LAW, ExecutorVersions.none())
    }

    private static StageVisit signalled(int number, RuleRef rule = REVIEW_REVISION, SignalSource source = SignalSource.STAGE) {
        new StageVisit(number, VisitOpening.SIGNALLED, new EntryReason(rule, source))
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

    private static String text(JsonNode tree) {
        TaskStateJson.mapper().writeValueAsString(tree)
    }

    /** {@code state} written, edited by {@code edit} as a tree, and read back. */
    private static TaskState readEdited(TaskState state, Closure edit) {
        def json = tree(write(state))
        edit(json)
        read(text(json))
    }

    // FR6, D7: the counts, the lifetime total and the visit naming the rule and the source come back
    // Scenario: git/git-task-persistence / A transition's record round-trips
    def "a state after two signalled transitions of one rule survives the write and the read"() {
        given:
        def state = afterTwoTransitions()

        when:
        def back = read(write(state))

        then: 'the state as written'
        back == state

        and: 'the counts and the lifetime total'
        back.transitions().ofRule(REVIEW_REVISION) == 2
        back.transitions().task() == 2
        back.transitions().lifetime() == 2

        and: 'a visit naming the same rule and source'
        back.visit() == signalled(5)
        back.visit().reason() == new EntryReason(REVIEW_REVISION, SignalSource.STAGE)
        back.transitions().sinceHumanAct() == [signalled(3), signalled(5)]
    }

    // FR6, D7: the shape on the wire, every count in words beside the visits it derives from
    // Scenario: git/git-task-persistence / A transition's record round-trips
    def "the transitions and the reason are written as the counts, the lifetime total and the visits"() {
        when:
        def json = tree(write(afterTwoTransitions()))

        then:
        text(json.get('visit')) == '{"number":5,"openedBy":"signalled","reason":{"stage":"review","signal":"needs-revision","source":"stage"}}'
        text(json.get('transitions')) == '{"perRule":[{"stage":"review","signal":"needs-revision","count":2}],"task":2,"lifetime":2,' +
                '"sinceHumanAct":[' +
                '{"number":3,"openedBy":"signalled","reason":{"stage":"review","signal":"needs-revision","source":"stage"}},' +
                '{"number":5,"openedBy":"signalled","reason":{"stage":"review","signal":"needs-revision","source":"stage"}}]}'
    }

    // FR8, D6: after a human act the working counts are zero and the lifetime total is still written
    def "a task whose working counts were reset writes its lifetime total with no counts"() {
        given:
        def state = at('implement', new StageVisit(9, VisitOpening.DECIDED), TransitionCounts.recorded([], 7))

        when:
        def json = tree(write(state))

        then:
        text(json.get('transitions')) == '{"perRule":[],"task":0,"lifetime":7,"sinceHumanAct":[]}'
        read(write(state)) == state
        read(write(state)).transitions().lifetime() == 7
    }

    // FR7: two rules count apart, in the order they first fired
    def "two rules are counted apart on the wire and read back"() {
        given:
        def counts = TransitionCounts.recorded([
            signalled(3),
            signalled(5, REVIEW_REPLAN, SignalSource.ARBITER),
            signalled(7)
        ], 4)
        def state = at('implement', signalled(7), counts)

        when:
        def written = write(state)

        then:
        text(tree(written).get('transitions').get('perRule')) ==
                '[{"stage":"review","signal":"needs-revision","count":2},{"stage":"review","signal":"replan","count":1}]'
        read(written) == state
        read(written).transitions().ofRule(REVIEW_REPLAN) == 1
    }

    // NFR-R3: a document of before this change, no transitions field, reads as zero counts
    // Scenario: git/git-task-persistence / A state file with no transitions reads as zero counts
    def "a state file with no transitions field reads as zero counts and no pending signal"() {
        given: 'a document as model-task-run-aggregate wrote it'
        def json = '{"version":2,"position":{"type":"atStage","stage":"implement"},"attemptsUsed":0,"attempts":[],' +
                '"totals":{"byRole":{},"cost":{"priced":0,"unpricedTokens":{},"complete":true},"rounds":0},' +
                '"executorVersions":{},"visit":{"number":4,"openedBy":"advanced"}}'

        when:
        def state = read(json)

        then:
        state.transitions() == TransitionCounts.none()
        state.transitions().task() == 0
        state.transitions().lifetime() == 0
        state.transitions().perRule().isEmpty()
        state.pendingSignal().isEmpty()
        state.visit().reason() == null
    }

    // NFR-R3: no transitions, no reason, no pending signal — none of the three fields is written
    // Scenario: git/git-task-persistence / A run with no rule writes no transitions field
    def "a state with no transition and no pending signal writes none of the new fields"() {
        when:
        def json = tree(write(at('implement', new StageVisit(4, VisitOpening.ADVANCED))))

        then:
        !json.has('transitions')
        !json.has('pendingSignal')
        !json.get('visit').has('reason')
        json.fieldNames().toList() == [
            'version',
            'position',
            'attemptsUsed',
            'attempts',
            'totals',
            'executorVersions',
            'visit'
        ]
    }

    // FR6: every source word, in the visit reason and in the pending signal
    // Scenario: git/git-task-persistence / Every signal source word survives the wire
    def "a visit and a pending signal from the source #source survive the wire as '#word'"() {
        given:
        def visit = signalled(3, REVIEW_REVISION, source)
        def state = new TaskState(new Position.AwaitingApproval('review'), visit, 0, [], UsageSnapshot.EMPTY,
        ExecutorVersions.none(), [], 0, TransitionCounts.recorded([visit], 1), Optional.of(new PendingSignal(NEEDS_REVISION, source)))

        when:
        def written = write(state)
        def json = tree(written)

        then:
        json.get('visit').get('reason').get('source').textValue() == word
        json.get('transitions').get('sinceHumanAct').get(0).get('reason').get('source').textValue() == word
        json.get('pendingSignal').get('source').textValue() == word
        read(written) == state
        read(written).visit().reason().source() == source
        read(written).pendingSignal().get().source() == source

        where:
        source << SignalSource.values().toList()
        word = source.wire()
    }

    // FR6: the source words are the manifest's by-list words, the three of the spec
    def "the source words are stage, arbiter and human"() {
        expect:
        SignalSource.values()*.wire() == ['stage', 'arbiter', 'human']
    }

    // FR6: an unknown source word is a located read error, the word itself not repeated
    // Scenario: git/git-task-persistence / Every signal source word survives the wire
    def "a source word '#token' at #field is a malformed state file naming the field"() {
        given:
        def visit = signalled(3)
        def state = new TaskState(new Position.AwaitingApproval('review'), visit, 0, [], UsageSnapshot.EMPTY,
        ExecutorVersions.none(), [], 0, TransitionCounts.recorded([visit], 1), Optional.of(new PendingSignal(NEEDS_REVISION, SignalSource.STAGE)))

        when:
        readEdited(state) { ObjectNode json ->
            (locate(json) as ObjectNode).put('source', token)
        }

        then:
        def e = thrown(MalformedStateFileException)
        e.message == "state.json: ${field}.source names no signal source"
        !e.message.contains("'${token}'")

        where:
        field | locate | token
        'visit.reason' | { ObjectNode it ->
            it.get('visit').get('reason')
        } | 'gnome'
        'visit.reason' | { ObjectNode it ->
            it.get('visit').get('reason')
        } | 'Stage'
        'transitions.sinceHumanAct[0].reason' | { ObjectNode it ->
            it.get('transitions').get('sinceHumanAct').get(0).get('reason')
        } | 'HUMAN'
        'pendingSignal' | { ObjectNode it ->
            it.get('pendingSignal')
        } | ''
    }

    // FR6, FR11: a missing field of a reason or a pending signal is refused, naming the field
    def "a document without #field is a malformed state file naming it"() {
        given:
        def visit = signalled(3)
        def state = new TaskState(new Position.AwaitingApproval('review'), visit, 0, [], UsageSnapshot.EMPTY,
        ExecutorVersions.none(), [], 0, TransitionCounts.recorded([visit], 1), Optional.of(new PendingSignal(NEEDS_REVISION, SignalSource.STAGE)))

        when:
        readEdited(state, edit)

        then:
        def e = thrown(MalformedStateFileException)
        e.message == "state.json: ${field} is missing"

        where:
        field | edit
        'visit.reason.stage' | { ObjectNode it ->
            (it.get('visit').get('reason') as ObjectNode).remove('stage')
        }
        'visit.reason.signal' | { ObjectNode it ->
            (it.get('visit').get('reason') as ObjectNode).remove('signal')
        }
        'visit.reason.source' | { ObjectNode it ->
            (it.get('visit').get('reason') as ObjectNode).remove('source')
        }
        'transitions.sinceHumanAct' | { ObjectNode it ->
            (it.get('transitions') as ObjectNode).remove('sinceHumanAct')
        }
        'transitions.perRule' | { ObjectNode it ->
            (it.get('transitions') as ObjectNode).remove('perRule')
        }
        'pendingSignal.signal' | { ObjectNode it ->
            (it.get('pendingSignal') as ObjectNode).remove('signal')
        }
        'pendingSignal.source' | { ObjectNode it ->
            (it.get('pendingSignal') as ObjectNode).remove('source')
        }
    }

    // D7: a signalled visit with no reason, or a reason on another visit, is no recorded visit
    def "#shape is a malformed state file naming #field"() {
        given:
        def state = afterTwoTransitions()

        when:
        readEdited(state, edit)

        then:
        def e = thrown(MalformedStateFileException)
        e.message.startsWith("state.json: ${field} is not a recorded visit: ")
        e.message.contains('StageVisit.reason must be present exactly when the visit is signalled')

        where:
        shape | field | edit
        'a signalled visit with no reason' | 'visit' | { ObjectNode it ->
            (it.get('visit') as ObjectNode).remove('reason')
        }
        'a reason on a decided visit' | 'visit' | { ObjectNode it ->
            (it.get('visit') as ObjectNode).put('openedBy', 'decided')
        }
        'a recorded transition with no reason' | 'transitions.sinceHumanAct[1]' | { ObjectNode it ->
            (it.get('transitions').get('sinceHumanAct').get(1) as ObjectNode).remove('reason')
        }
    }

    // D7: an unknown word in a recorded transition names that transition
    def "a recorded transition whose openedBy is unknown names its place in the list"() {
        when:
        readEdited(afterTwoTransitions()) { ObjectNode it ->
            (it.get('transitions').get('sinceHumanAct').get(0) as ObjectNode).put('openedBy', 'merged')
        }

        then:
        def e = thrown(MalformedStateFileException)
        e.message == 'state.json: transitions.sinceHumanAct[0].openedBy names no visit opening'
    }

    // D6, D7: the written counts are checked against the visits they derive from
    def "#shape is a malformed state file"() {
        when:
        readEdited(afterTwoTransitions(), edit)

        then:
        def e = thrown(MalformedStateFileException)
        e.message == "state.json: ${message}"

        where:
        shape | edit || message
        'a task count above the visits' | { ObjectNode it ->
            (it.get('transitions') as ObjectNode).put('task', 3)
        } || 'transitions.task is not the number of transitions.sinceHumanAct'
        'a task count below the visits' | { ObjectNode it ->
            (it.get('transitions') as ObjectNode).put('task', 1)
        } || 'transitions.task is not the number of transitions.sinceHumanAct'
        'a rule count off by one' | { ObjectNode it ->
            (it.get('transitions').get('perRule').get(0) as ObjectNode).put('count', 1)
        } || 'transitions.perRule is not the count of each rule in transitions.sinceHumanAct'
        'a rule count naming another rule' | { ObjectNode it ->
            (it.get('transitions').get('perRule').get(0) as ObjectNode).put('signal', 'replan')
        } || 'transitions.perRule is not the count of each rule in transitions.sinceHumanAct'
        'a rule count with no rule' | { ObjectNode it ->
            (it.get('transitions').get('perRule').get(0) as ObjectNode).remove('stage')
        } || 'transitions.perRule is not the count of each rule in transitions.sinceHumanAct'
        'no rule count for the visits' | { ObjectNode it ->
            (it.get('transitions') as ObjectNode).putArray('perRule')
        } || 'transitions.perRule is not the count of each rule in transitions.sinceHumanAct'
    }

    // D6, D7: counts the transitions could not have left are refused through the domain's check
    def "#shape is a malformed state file naming the counts"() {
        when:
        readEdited(afterTwoTransitions(), edit)

        then:
        def e = thrown(MalformedStateFileException)
        e.message.startsWith('state.json: transitions are not recorded counts: ')
        e.message.contains(detail)

        where:
        shape | edit || detail
        'a lifetime total below the task count' | { ObjectNode it ->
            (it.get('transitions') as ObjectNode).put('lifetime', 1)
        } || 'the lifetime total 1 is below the task count 2'
        'visits out of order' | { ObjectNode it ->
            (it.get('transitions').get('sinceHumanAct').get(1) as ObjectNode).put('number', 3)
        } || 'the recorded visit 3 does not follow the visit 3 before it'
    }

    // FR11, D12: the pending signal of a gate is written beside the gate position and read back
    // Scenario: git/git-task-persistence / The pending signal rides the passing round's commit
    def "a gate holding a pending signal writes the gate position and the pending signal together"() {
        given:
        def state = new TaskState(new Position.AwaitingApproval('review'), new StageVisit(4, VisitOpening.ADVANCED), 0,
                [passed().inVisit(4)], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0, TransitionCounts.none(),
                Optional.of(new PendingSignal(NEEDS_REVISION, SignalSource.STAGE)))

        when:
        def written = write(state)
        def json = tree(written)

        then:
        text(json.get('position')) == '{"type":"awaitingApproval","stage":"review"}'
        text(json.get('pendingSignal')) == '{"signal":"needs-revision","source":"stage"}'
        !json.has('transitions')
        read(written) == state
        read(written).pendingSignal() == Optional.of(new PendingSignal(NEEDS_REVISION, SignalSource.STAGE))
    }

    // FR11, D12: the approval commit's state carries no pending signal
    // Scenario: git/git-task-persistence / Approval consumes the pending signal
    def "the approval of a gate holding a pending signal writes no pendingSignal"() {
        given:
        def pipeline = PassPipelines.gated('review', 'implement')
        def gate = new TaskState(new Position.AwaitingApproval('review'), new StageVisit(4, VisitOpening.ADVANCED), 0,
                [passed().inVisit(4)], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0, TransitionCounts.none(),
                Optional.of(new PendingSignal(NEEDS_REVISION, SignalSource.STAGE)))

        when:
        def json = tree(write(gate.approved(pipeline)))

        then:
        json.get('visit').get('openedBy').textValue() == 'approved'
        !json.has('pendingSignal')
    }
}
