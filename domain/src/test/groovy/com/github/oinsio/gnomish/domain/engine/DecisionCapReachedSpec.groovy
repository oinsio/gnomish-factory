package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * {@link DecisionCapReached}, the typed "decision cap exhausted" of a parked request (FR6, NFR-C1 of
 * add-decision-arbiter): its history is the arbiter decisions recorded in the stage, in order; a cap below
 * one is refused; a report carries it only when the cap stopped the consult.
 */
class DecisionCapReachedSpec extends Specification {

    static Decision decision(String body, String stage, String author) {
        new Decision(body, stage, author, Instant.EPOCH, DecisionScope.TASK)
    }

    // FR6, D9 as amended 2026-12-07: the history is the decisions an arbiter wrote in that stage, in
    //     recorded order — an arbiter renamed since keeps its decisions in it; a human's never joins
    def "FR6: of() keeps only the arbiter decisions of the stage, in order"() {
        given:
        def first = decision('a', 'plan', 'claude')
        def second = decision('b', 'plan', 'claude-renamed')
        def decisions = [
            first,
            decision('human', 'plan', 'operator'),
            decision('tracker reply', 'plan', 'tracker'),
            decision('other stage', 'build', 'claude'),
            decision('no stage', null, 'claude'),
            decision('no author', 'plan', null),
            second
        ]

        expect:
        DecisionCapReached.of(3, decisions, 'plan') == new DecisionCapReached(3, [first, second])
    }

    // NFR-C1: a cap below one permits no consult and is no cap
    def "NFR-C1: a cap of #max is refused"() {
        when:
        new DecisionCapReached(max, [])

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains('maxDecisions')

        where:
        max << [0, -1]
    }

    def "NFR-C1: a cap of one is accepted and the history is copied and unmodifiable"() {
        given:
        def source = [
            decision('a', 'plan', 'claude')
        ]

        when:
        def cap = new DecisionCapReached(1, source)
        source << decision('b', 'plan', 'claude')

        then:
        cap.maxDecisions() == 1
        cap.decided()*.body() == ['a']

        when:
        cap.decided().add(decision('c', 'plan', 'claude'))

        then:
        thrown(UnsupportedOperationException)
    }

    // UX2: the report names the spent cap only when it carries one
    def "FR6: the shorter report forms carry no spent cap"() {
        given:
        def question = UntrustedText.agent('Pick one?')
        def cap = new DecisionCapReached(1, [])

        expect:
        new EscalationReport.DecisionNeeded(question, ConsultOptions.ofGnome([])).capReached() == null
        new EscalationReport.DecisionNeeded(question, ConsultOptions.ofGnome([]), []).capReached() == null
        new EscalationReport.DecisionNeeded(question, ConsultOptions.ofGnome([]), [], cap).capReached() == cap
        new EscalationReport.DecisionNeeded(question, ConsultOptions.ofGnome([]), [], cap) != new EscalationReport.DecisionNeeded(question, ConsultOptions.ofGnome([]), [])
    }
}
