package com.github.oinsio.gnomish.adapter.git.state

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ObjectNode
import com.github.oinsio.gnomish.domain.engine.EntryReason
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RefusedSignal
import com.github.oinsio.gnomish.domain.engine.ResultLevel
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TransitionCounts
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.SignalFindings
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * The findings of a refused transition in {@code state.json} (FR7, NFR-R2 of add-signal-transitions;
 * design D11): what a round gave with the signal reads back with the refusal, and a broken refusal is
 * refused. {@code LawOptionWireSpec} holds the form without findings.
 */
class RefusedTransitionWireSpec extends Specification {

    private static final RefusedSignal BY_ROUND = new RefusedSignal(
    new EntryReason(new RuleRef('build', new Signal('plan-invalid')), SignalSource.STAGE), SignalFindings.TWO)

    private static TaskState refusing(RefusedSignal refused) {
        new TaskState(new Position.AtStage('build'), StageVisit.first(), 0, [], UsageSnapshot.EMPTY,
        ExecutorVersions.none(), [], 0, TransitionCounts.none(), Optional.empty(), Optional.of(refused))
    }

    private static ObjectNode stateTree(TaskState state) {
        TaskStateJson.mapper().valueToTree(StateJsonMapper.toDto(state)) as ObjectNode
    }

    private static TaskState readState(JsonNode json) {
        StateJsonMapper.fromDto(StateJsonMapper.readDto(UntrustedText.branchDocument(TaskStateJson.mapper().writeValueAsString(json))))
    }

    // Scenario: git/git-task-persistence / A refusal with findings round-trips
    def "FR7, NFR-R2: a refused transition reads back with its two findings, each with its level and fingerprint"() {
        given:
        def refused = BY_ROUND
        def state = refusing(refused)

        when:
        def json = stateTree(state)

        then:
        readState(json).refusedTransition() == Optional.of(refused)
        readState(json) == state
        readState(json).refusedTransition().get().findings()*.level() == [
            ResultLevel.ERROR,
            ResultLevel.NOTE
        ]
        readState(json).refusedTransition().get().findings()*.fingerprint() == [
            SignalFindings.BLOCKING.fingerprint(),
            Optional.empty()
        ]
        json.get('refusedTransition').fieldNames().toList() == [
            'stage',
            'signal',
            'source',
            'findings'
        ]
    }

    // FR7: the refusal is branch content, so a broken one fails closed and names its place
    def "a refused transition with #what is a malformed state file"() {
        given:
        def json = stateTree(refusing(BY_ROUND))
        edit(json.get('refusedTransition') as ObjectNode)

        when:
        readState(json)

        then:
        def e = thrown(MalformedStateFileException)
        e.message == "state.json: ${problem}"

        where:
        what | edit || problem
        'findings beside a decision\'s signal' | {
            it.put('source', 'arbiter')
        } || 'refusedTransition is not a recorded refusal: RefusedSignal.findings must be empty for a decision\'s signal, got the source arbiter'
        'a finding with no level' | {
            (it.get('findings').get(1) as ObjectNode).remove('level')
        } || 'refusedTransition.findings[1].level is missing'
        'an unknown source' | {
            it.put('source', 'Nobody')
        } || 'refusedTransition.source names no signal source'
    }
}
