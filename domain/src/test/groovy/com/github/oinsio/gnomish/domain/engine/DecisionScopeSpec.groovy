package com.github.oinsio.gnomish.domain.engine

import spock.lang.Specification

/**
 * DecisionScope: the decision-scope wire vocabulary (FR1, FR9 of add-decision-arbiter; design D8 as
 * amended 2026-12-07) — every constant has one token, every token reads back to its constant, and a
 * token outside the set reads as nothing, so each reader decides what an unknown token means.
 */
class DecisionScopeSpec extends Specification {

    // FR9: the round trip covers every constant, so a constant added on one side only fails here
    def "FR9: #scope reads back from its own wire token"() {
        expect:
        DecisionScope.fromWire(scope.wire()) == Optional.of(scope)

        where:
        scope << DecisionScope.values()
    }

    // FR9, D8: the tokens are the words a manifest spells, task the default; item is deferred
    def "FR9: the wire tokens are task and stage, and task is the default"() {
        expect:
        DecisionScope.values()*.wire() == ['task', 'stage']
        DecisionScope.DEFAULT == DecisionScope.TASK
    }

    // FR9: an unknown token, a constant's Java name and a differently cased token read as nothing
    def "FR9: the token '#token' names no scope"() {
        expect:
        DecisionScope.fromWire(token) == Optional.empty()

        where:
        token << [
            '',
            'item',
            'TASK',
            'Stage',
            'global'
        ]
    }
}
