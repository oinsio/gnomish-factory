package com.github.oinsio.gnomish.adapter.git.state

import com.fasterxml.jackson.databind.exc.InvalidTypeIdException
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.ConsultOption
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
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
 * The recorded arbiter consult on a {@code state.json} {@code decisionNeeded} stop (FR5, FR6, NFR-R1 of
 * add-decision-arbiter; design D12 as amended 2026-12-07): every outcome kind survives the write and
 * the read, iterated over the sealed type's permitted subclasses so a kind mapped on one side only
 * fails here (testing.md, "Every wire vocabulary has a round-trip spec"), and so does every scope (FR9,
 * D8 as amended), an absent or unknown scope token reading as task; a stop with no consult keeps its
 * bytes and an absent {@code consult} reads as absent; an unknown {@code consult.type} makes the
 * document unreadable rather than a request no arbiter answered.
 */
class StateConsultWireSpec extends Specification {

    private static final Instant STARTED_AT = Instant.parse('2026-10-07T09:00:00Z')
    private static final Instant AT = Instant.parse('2026-12-07T10:15:30.123Z')
    private static final Stop.DecisionNeeded REQUEST = new Stop.DecisionNeeded(UntrustedText.branchDocument('Ship it?'),
    ConsultOptions.ofGnome([
        UntrustedText.branchDocument('yes'),
        UntrustedText.branchDocument('no')
    ]))

    /** Each outcome kind with its texts, as the branch document carries them. */
    private static final Map<Class, RecordedConsult.Outcome> SAMPLES = [
        (RecordedConsult.Decided) : new RecordedConsult.Decided(new ConsultOption.Gnome(UntrustedText.branchDocument('yes')),
        UntrustedText.branchDocument('rule 2 says ship')),
        (RecordedConsult.CannotDecide) : new RecordedConsult.CannotDecide(UntrustedText.branchDocument('no rule covers it')),
        (RecordedConsult.CannotConsult): new RecordedConsult.CannotConsult(UntrustedText.branchDocument('environment: box not created')),
    ]

    private static TaskState stateWith(Stop stop) {
        def record = AttemptRecords.of(0, AttemptRecord.Result.DECISION_NEEDED, STARTED_AT, [], ExecutorUsage.none(), [], stop)
        new TaskState(new Position.AtStage('implement'), StageVisit.first(), 0, [record], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0)
    }

    private static String write(TaskState state) {
        TaskStateJson.mapper().writeValueAsString(StateJsonMapper.toDto(state))
    }

    private static TaskState read(String json) {
        StateJsonMapper.fromDto(StateJsonMapper.readDto(UntrustedText.branchDocument(json)))
    }

    private static def stopNode(Stop stop) {
        TaskStateJson.mapper().readTree(write(stateWith(stop))).get('attempts').get(0).get('stop')
    }

    // NFR-R1, D12: no hand-listed subset — every permitted outcome kind has a sample and comes back equal
    def "a consult recorded as #kind.simpleName survives the state.json write and read"() {
        given:
        def outcome = SAMPLES[kind]

        when:
        def state = stateWith(REQUEST.consulted(new RecordedConsult('claude@built-in', DecisionScope.TASK, AT, outcome, [])))

        then:
        outcome != null
        read(write(state)) == state

        where:
        kind << (RecordedConsult.Outcome.getPermittedSubclasses() as List)
    }

    // NFR-R1, D12: a decided consult that gave no rationale survives as one with none
    def "a decided consult with no rationale survives the write and read"() {
        given:
        def state = stateWith(REQUEST.consulted(new RecordedConsult('claude', DecisionScope.TASK, AT,
                new RecordedConsult.Decided(new ConsultOption.Gnome(UntrustedText.branchDocument('yes')), null), [])))

        expect:
        read(write(state)) == state
    }

    // NFR-R1, D12: the consult is written beside the question, its fields named as the contract states
    def "the consult is written as a typed object on the stop, the #kind form"() {
        expect:
        stopNode(REQUEST.consulted(new RecordedConsult('claude', DecisionScope.TASK, AT, outcome, []))).get('consult').toString() == json

        where:
        kind | outcome || json
        'decided' | SAMPLES[RecordedConsult.Decided] ||
                '{"type":"decided","author":"claude","scope":"task","at":"2026-12-07T10:15:30.123Z","chosen":"yes","rationale":"rule 2 says ship","denials":[]}'
        'cannotDecide' | SAMPLES[RecordedConsult.CannotDecide] ||
                '{"type":"cannotDecide","author":"claude","scope":"task","at":"2026-12-07T10:15:30.123Z","reason":"no rule covers it","denials":[]}'
        'cannotConsult' | SAMPLES[RecordedConsult.CannotConsult] ||
                '{"type":"cannotConsult","author":"claude","scope":"task","at":"2026-12-07T10:15:30.123Z","reason":"environment: box not created","denials":[]}'
    }

    // FR9, D8: no hand-listed subset — every scope survives the write and read, spelled by its wire token
    def "a consult recorded with scope #scope survives the write and read as the token '#scope.wire()'"() {
        given:
        def state = stateWith(REQUEST.consulted(new RecordedConsult('claude', scope, AT, SAMPLES[RecordedConsult.CannotDecide], [])))

        expect:
        read(write(state)) == state
        stopNode(state.attempts()[0].stop()).get('consult').get('scope').textValue() == scope.wire()

        where:
        scope << DecisionScope.values()
    }

    // FR9, D8: additive — a consult written before the scope existed, or with a token this build does
    // not know, reads as task: a decision shown too widely before it is lost
    def "a consult whose scope is #form reads with scope task"() {
        given:
        def json = write(stateWith(REQUEST.consulted(new RecordedConsult('claude', DecisionScope.STAGE, AT, outcome, []))))
        .replace('"scope":"stage",', replacement)

        expect:
        (read(json).attempts()[0].stop() as Stop.DecisionNeeded).consult() ==
                new RecordedConsult('claude', DecisionScope.TASK, AT, outcome, [])

        where:
        form | replacement | outcome
        'absent' | '' | SAMPLES[RecordedConsult.Decided]
        'absent' | '' | SAMPLES[RecordedConsult.CannotDecide]
        'absent' | '' | SAMPLES[RecordedConsult.CannotConsult]
        'an unknown token' | '"scope":"item",' | SAMPLES[RecordedConsult.Decided]
        'an unknown token' | '"scope":"item",' | SAMPLES[RecordedConsult.CannotDecide]
        'an unknown token' | '"scope":"item",' | SAMPLES[RecordedConsult.CannotConsult]
    }

    // NFR-R1, D12: additive — a request no arbiter was asked about keeps its bytes, and reads back as such
    def "a stop with no consult writes no consult field and reads back with none"() {
        when:
        def node = stopNode(REQUEST)

        then:
        node.toString() == '{"type":"decisionNeeded","question":"Ship it?","options":["yes","no"]}'
        (read(write(stateWith(REQUEST))).attempts()[0].stop() as Stop.DecisionNeeded).consult() == null
    }

    // D3 of type-untrusted-text: what comes off the branch is the branch's text
    def "a consult's texts are re-minted as branch text on the read"() {
        given:
        def json = write(stateWith(REQUEST.consulted(new RecordedConsult('claude', DecisionScope.TASK, AT,
                new RecordedConsult.Decided(new ConsultOption.Gnome(UntrustedText.agent('yes')), UntrustedText.agent('because')), []))))

        when:
        def consult = (read(json).attempts()[0].stop() as Stop.DecisionNeeded).consult()
        def decided = consult.outcome() as RecordedConsult.Decided

        then:
        decided.chosen().wording() == UntrustedText.branchDocument('yes')
        decided.rationale() == UntrustedText.branchDocument('because')
        consult.at() == AT
    }

    // NFR-R1, D12: a kind this build does not know fails closed — never read as an unanswered request
    def "an unknown consult.type makes the document unreadable"() {
        given:
        def json = write(stateWith(REQUEST.consulted(new RecordedConsult('claude', DecisionScope.TASK, AT, SAMPLES[RecordedConsult.CannotDecide], []))))
        .replace('"type":"cannotDecide"', '"type":"somethingNew"')

        when:
        read(json)

        then:
        def e = thrown(UncheckedIOException)
        e.message.contains('state.json')
        e.cause instanceof InvalidTypeIdException
    }
}
