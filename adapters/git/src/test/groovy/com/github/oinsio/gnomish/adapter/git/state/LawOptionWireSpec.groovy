package com.github.oinsio.gnomish.adapter.git.state

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ObjectNode
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.TaskRecord
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.ConsultOption
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionCapReached
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.EntryReason
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedConsult
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RefusedSignal
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskRun
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TransitionCounts
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.untrustedtext.Provenance
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * The options the law added to a decision request, the signal a decision gives and the transition a
 * limit refused survive {@code state.json} and {@code task.json} (FR9, NFR-R1, NFR-R3 of
 * add-signal-transitions; design D8, D16): every holder of a consult's option list reads back the list
 * it wrote, each option with its origin and a law's option with its signal, and a document with none
 * of them keeps the bytes it had before the fields existed.
 */
class LawOptionWireSpec extends Specification {

    private static final Instant AT = Instant.parse('2026-12-27T10:15:30Z')
    private static final UntrustedText QUESTION = UntrustedText.branchDocument('Ship it?')
    private static final ConsultOption.Law REPLAN =
    new ConsultOption.Law(UntrustedText.branchDocument('Return the plan'), new Signal('plan-invalid'))
    private static final ConsultOption.Law SPLIT =
    new ConsultOption.Law(UntrustedText.branchDocument('Split the task'), new Signal('split-task'))
    private static final ConsultOptions OPTIONS = new ConsultOptions([
        UntrustedText.branchDocument('yes'),
        UntrustedText.branchDocument('no')
    ], [REPLAN, SPLIT])
    private static final RefusedSignal REFUSED = new RefusedSignal(new EntryReason(new RuleRef('build', REPLAN.signal()), SignalSource.ARBITER), [])

    private static RecordedConsult chose(ConsultOption option) {
        new RecordedConsult('claude', DecisionScope.TASK, AT, new RecordedConsult.Decided(option, UntrustedText.branchDocument('why')), [])
    }

    private static TaskState stateWith(Stop stop, Optional<RefusedSignal> refused = Optional.empty()) {
        def record = AttemptRecords.of(0, AttemptRecord.Result.DECISION_NEEDED, AT, [], ExecutorUsage.none(), [], stop)
        new TaskState(new Position.AtStage('build'), StageVisit.first(), 0, [record], UsageSnapshot.EMPTY,
        ExecutorVersions.none(), [], 1, TransitionCounts.none(), Optional.empty(), refused)
    }

    private static ObjectNode stateTree(TaskState state) {
        TaskStateJson.mapper().valueToTree(StateJsonMapper.toDto(state)) as ObjectNode
    }

    private static TaskState readState(JsonNode json) {
        StateJsonMapper.fromDto(StateJsonMapper.readDto(UntrustedText.branchDocument(TaskStateJson.mapper().writeValueAsString(json))))
    }

    private static ObjectNode taskTree(List<Decision> decisions, RecordedOutcome outcome = null) {
        def context = new TaskContext('task-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), decisions)
        def birth = new TaskRecord(context, 'abc123', AT, null, null, false, BasePin.UNPINNED, [])
        def dto = outcome == null ? TaskJsonMapper.birth(birth)
                : TaskJsonMapper.toDto(birth, new TaskRun(context, stateWith(Stop.none()), outcome, null, false))
        TaskStateJson.mapper().valueToTree(dto) as ObjectNode
    }

    private static TaskRecord readTask(JsonNode json) {
        TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(TaskStateJson.mapper().writeValueAsString(json))))
    }

    private static Decision decision(Signal signal, ConsultOptions options = OPTIONS) {
        new Decision('Return the plan', 'build', 'claude', AT, new EscalationReport.DecisionNeeded(QUESTION, options), DecisionScope.TASK, null, Optional.ofNullable(signal))
    }

    private static JsonNode stopNode(JsonNode state) {
        state.get('attempts').get(0).get('stop')
    }

    // Scenario: git/git-task-persistence / The law's options round-trip
    def "FR9: a stop on two options of the gnome and one of the law reads back the same three, the law's with its signal"() {
        given:
        def three = new ConsultOptions(OPTIONS.gnome(), [REPLAN])

        when:
        def stop = readState(stateTree(stateWith(new Stop.DecisionNeeded(QUESTION, three, null)))).attempts().last().stop()

        then:
        (stop as Stop.DecisionNeeded).options().all() == three.all()
        three.all().size() == 3
        (stop as Stop.DecisionNeeded).options().law()*.signal() == [REPLAN.signal()]
    }

    // FR9, NFR-R1: a pickup after the round commit offers the arbiter the list the round recorded
    def "a round's request reads back every option with its origin, and the consult's choice #choice"() {
        given:
        def state = stateWith(new Stop.DecisionNeeded(QUESTION, OPTIONS, chose(chosen)))

        when:
        def json = stateTree(state)

        then:
        readState(json) == state
        stopNode(json).get('options').toString() == '["yes","no"]'
        stopNode(json).get('lawOptions').toString() ==
                '[{"text":"Return the plan","signal":"plan-invalid"},{"text":"Split the task","signal":"split-task"}]'
        stopNode(json).get('consult').get('chosen').textValue() == chosen.wording().raw()
        stopNode(json).get('consult').get('signal')?.textValue() == signal

        where:
        choice | chosen || signal
        'of a law\'s option' | REPLAN || 'plan-invalid'
        'of the gnome\'s option' | new ConsultOption.Gnome(UntrustedText.branchDocument('yes')) || null
    }

    // FR9, FR10: the recorded decision says which options the law added and which signal it gave
    def "a decision reads back the options it answered with their origin and the signal it gave: #given"() {
        given:
        def recorded = decision(signal)

        when:
        def entry = taskTree([recorded])

        then:
        readTask(entry).context().decisions() == [recorded]
        entry.get('decisions').get(0).get('lawOptions').size() == 2
        entry.get('decisions').get(0).get('signal')?.textValue() == given

        where:
        signal | given
        REPLAN.signal() | 'plan-invalid'
        null | null
    }

    // FR9, UX3: a parked question keeps the law's options, so a re-park lists them again
    def "a parked question reads back the law's options and the consult"() {
        given:
        def report = new EscalationReport.DecisionNeeded(QUESTION, OPTIONS, [chose(REPLAN)])

        when:
        def json = taskTree([], new RecordedOutcome.Escalated(report))

        then:
        (readTask(json).outcome() as RecordedOutcome.Escalated).report() == report
    }

    // D17 of add-decision-arbiter: a spent cap names decisions by their number; the signal is a part of the match
    def "a spent cap over a decision that gave a signal reads back that decision"() {
        given:
        def first = decision(null)
        def second = decision(REPLAN.signal())
        def report = new EscalationReport.DecisionNeeded(QUESTION, OPTIONS, [], new DecisionCapReached(1, [second]))

        when:
        def read = readTask(taskTree([first, second], new RecordedOutcome.Escalated(report)))

        then:
        (read.outcome() as RecordedOutcome.Escalated).report().capReached().decided() == [second]
    }

    // NFR-R1: the refused transition rides the commit that records its signal, so a pickup reads it and never infers it
    def "a refused transition by #source reads back with its rule and source"() {
        given:
        def refused = new RefusedSignal(new EntryReason(REFUSED.reason().rule(), source), [])
        def state = stateWith(Stop.none(), Optional.of(refused))

        when:
        def json = stateTree(state)

        then:
        readState(json) == state
        json.get('refusedTransition').toString() == '{"stage":"build","signal":"plan-invalid","source":"' + source.wire() + '"}'

        where:
        source << SignalSource.values()
    }

    // NFR-R1: a pending poll is added after the state is built; the refused transition stays
    def "a state with no refused transition writes no field and reads back none"() {
        when:
        def json = stateTree(stateWith(Stop.none()))

        then:
        !json.has('refusedTransition')
        readState(json).refusedTransition().isEmpty()
    }

    // Scenario: git/git-task-persistence / A request with no law option keeps its bytes
    // NFR-R3: a request with no law's option and a decision with no signal write the bytes they wrote before
    def "a request of the gnome's options alone writes none of the new fields"() {
        given:
        def gnomeOnly = ConsultOptions.ofGnome(OPTIONS.gnome())
        def stop = new Stop.DecisionNeeded(QUESTION, gnomeOnly, chose(new ConsultOption.Gnome(UntrustedText.branchDocument('yes'))))
        def outcome = new RecordedOutcome.Escalated(new EscalationReport.DecisionNeeded(QUESTION, gnomeOnly))

        when:
        def json = stateTree(stateWith(stop)).toString() + taskTree([decision(null, gnomeOnly)], outcome).toString()

        then:
        !json.contains('lawOptions')
        !json.contains('signal')
    }

    // D3 of type-untrusted-text: what comes off the branch is the branch's text, whoever wrote it first
    def "a law's option is re-minted as branch text"() {
        given:
        def minted = new ConsultOptions([], [
            new ConsultOption.Law(UntrustedText.manifest('Return the plan'), REPLAN.signal())
        ])

        when:
        def stop = readState(stateTree(stateWith(new Stop.DecisionNeeded(QUESTION, minted, null)))).attempts()[0].stop() as Stop.DecisionNeeded

        then:
        stop.options().law()[0].wording().provenance() == Provenance.BRANCH_DOCUMENT
    }

    // FR1: a name outside the grammar and a missing field fail closed, naming the place and never the name
    def "#what is a malformed state file naming #field"() {
        given:
        def json = stateTree(stateWith(new Stop.DecisionNeeded(QUESTION, OPTIONS, chose(REPLAN)), Optional.of(REFUSED)))
        edit(json)

        when:
        readState(json)

        then:
        def e = thrown(MalformedStateFileException)
        e.message.startsWith("state.json: ${field} is ${problem}")
        !e.message.contains('Bad Name')

        where:
        what | edit || field | problem
        'a law\'s option with a bad signal' | {
            (stopNode(it).get('lawOptions').get(1) as ObjectNode).put('signal', 'Bad Name')
        } || 'stop.lawOptions[1].signal' | 'not a signal name'
        'a law\'s option with no signal' | {
            (stopNode(it).get('lawOptions').get(0) as ObjectNode).remove('signal')
        } || 'stop.lawOptions[0].signal' | 'missing'
        'a law\'s option with no text' | {
            (stopNode(it).get('lawOptions').get(0) as ObjectNode).remove('text')
        } || 'stop.lawOptions[0].text' | 'missing'
        'a chosen option with a bad signal' | {
            (stopNode(it).get('consult') as ObjectNode).put('signal', 'Bad Name')
        } || 'consult.signal' | 'not a signal name'
        'a refused transition with no stage' | {
            (it.get('refusedTransition') as ObjectNode).remove('stage')
        } || 'refusedTransition.stage' | 'missing'
    }

    def "#what of task.json is a malformed task file naming #field"() {
        given:
        def json = taskTree([decision(REPLAN.signal())], new RecordedOutcome.Escalated(new EscalationReport.DecisionNeeded(QUESTION, OPTIONS, [chose(REPLAN)])))
        edit(json)

        when:
        readTask(json)

        then:
        def e = thrown(MalformedStateFileException)
        e.message.startsWith("task.json: ${field} is not a signal name")

        where:
        what | edit || field
        'a decision\'s bad signal' | {
            (it.get('decisions').get(0) as ObjectNode).put('signal', 'Bad Name')
        } || 'decision #1.signal'
        'a decision\'s bad law option' | {
            (it.get('decisions').get(0).get('lawOptions').get(0) as ObjectNode).put('signal', 'Bad Name')
        } || 'decision #1.lawOptions[0].signal'
        'a parked question\'s bad law option' | {
            (it.get('outcome').get('report').get('lawOptions').get(0) as ObjectNode).put('signal', 'Bad Name')
        } || 'decisionNeeded.lawOptions[0].signal'
        'a parked consult\'s bad signal' | {
            (it.get('outcome').get('report').get('consults').get(0) as ObjectNode).put('signal', 'Bad Name')
        } || 'consult.signal'
    }
}
