package com.github.oinsio.gnomish.domain.engine

import spock.lang.Specification

/**
 * The words of {@link EscalationReport.TransitionStopped.Reason} (testing.md, wire-vocabulary
 * rule): every reason round-trips its word, the words are the ones the state file persists, and a
 * token naming no reason reads as none.
 *
 * <p>FR7 of add-signal-transitions.
 */
class TransitionStoppedReasonWireSpec extends Specification {

    // FR7: every reason survives its word, iterated over values(), never a hand-listed subset
    def "#reason round-trips through its word"() {
        expect:
        EscalationReport.TransitionStopped.Reason.fromWire(reason.wire()) == Optional.of(reason)

        where:
        reason << EscalationReport.TransitionStopped.Reason.values()
    }

    // FR7: the persisted words, pinned so a rename fails here and not on a branch written before it
    def "#reason is written as #word"() {
        expect:
        reason.wire() == word

        where:
        reason || word
        EscalationReport.TransitionStopped.Reason.RULE_LIMIT || 'ruleLimit'
        EscalationReport.TransitionStopped.Reason.TASK_LIMIT || 'taskLimit'
        EscalationReport.TransitionStopped.Reason.NO_PROGRESS || 'noProgress'
    }

    // FR7: an unknown token is no reason, compared exactly
    def "the token #token names no reason"() {
        expect:
        EscalationReport.TransitionStopped.Reason.fromWire(token).isEmpty()

        where:
        token << [
            '',
            'RULE_LIMIT',
            'RuleLimit',
            'rule-limit',
            'limit'
        ]
    }
}
