package com.github.oinsio.gnomish.domain.engine

import java.time.Instant
import spock.lang.Specification

/**
 * Decision: a single human decision carried as context (design D6). Contract:
 * {@code body} is non-blank free text; {@code stage}, {@code author} and
 * {@code time} are optional metadata the engine never interprets. Inert value
 * data compared by content. Implements FR7 of add-stage-engine.
 */
class DecisionSpec extends Specification {

    // FR7: a decision carries a free-text body plus optional stage/author/time
    def "a decision exposes body and optional metadata exactly as constructed"() {
        given: 'a moment the decision was recorded'
        def when = Instant.parse('2026-07-16T10:15:30Z')

        when: 'a decision is created with all components'
        def decision = new Decision('use library X, not Y', 'build', 'alice', when, DecisionScope.TASK)

        then: 'each component is exposed exactly as constructed'
        decision.body() == 'use library X, not Y'
        decision.stage() == 'build'
        decision.author() == 'alice'
        decision.time() == when
    }

    // FR7: a validated body round-trips exactly — it is not silently emptied
    // (pins requireNonBlank's return against an empty-string return mutation)
    def "a validated body round-trips the constructed text"() {
        expect: 'the accessor returns the exact non-blank body it was built with'
        new Decision('approved by lead', null, null, null, DecisionScope.TASK).body() == 'approved by lead'
    }

    // FR7: stage, author and time are optional — the engine never requires them
    def "optional metadata accepts null and is exposed as null"() {
        when: 'a decision is created with only a body'
        def decision = new Decision('ship it', null, null, null, DecisionScope.TASK)

        then: 'the optional components are null'
        decision.body() == 'ship it'
        decision.stage() == null
        decision.author() == null
        decision.time() == null
    }

    // FR7: a decision with no body is meaningless context — rejected
    def "blank body is rejected with the component name in the message"() {
        when: 'a decision is created with a blank body'
        new Decision(body, null, null, null, DecisionScope.TASK)

        then: 'construction fails and the message names the blank component'
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('Decision.body')

        where:
        body << ['', '   ', '\t', ' \n']
    }

    // FR9 of extract-agent-round-runner: the four-component form records no question; the full form
    // carries the request it answers, compared by content
    def "a decision answers the request it was built with, or none"() {
        given:
        def asked = new EscalationReport.DecisionNeeded(
                com.github.oinsio.gnomish.untrustedtext.UntrustedText.agent('Which?'), ConsultOptions.ofGnome([]))

        expect:
        new Decision('ship it', null, null, null, DecisionScope.TASK).answers() == null
        new Decision('ship it', 'build', 'bob', null, asked, DecisionScope.TASK).answers() == asked
        new Decision('ship it', 'build', 'bob', null, asked, DecisionScope.TASK) != new Decision('ship it', 'build', 'bob', null, DecisionScope.TASK)
    }

    // FR9, D8 (second amendment of 2026-12-07) of add-decision-arbiter: a decision overrules an earlier
    //     record by its number, counted from one, or none; the shorter forms overrule none
    def "a decision carries the number of the record it supersedes, or none"() {
        given:
        def asked = new EscalationReport.DecisionNeeded(
                com.github.oinsio.gnomish.untrustedtext.UntrustedText.agent('Which?'), ConsultOptions.ofGnome([]))

        expect:
        new Decision('veto', 'build', 'bob', null, asked, DecisionScope.TASK, number).supersedes() == number
        new Decision('ship it', null, null, null, DecisionScope.TASK).supersedes() == null
        new Decision('ship it', null, null, null, asked, DecisionScope.TASK).supersedes() == null
        new Decision('veto', null, null, null, null, DecisionScope.TASK, 2) != new Decision('veto', null, null, null, null, DecisionScope.TASK, 3)
        new Decision('veto', null, null, null, null, DecisionScope.TASK, 2) != new Decision('veto', null, null, null, DecisionScope.TASK)

        where:
        number << [1, 2, 41, null]
    }

    // FR9, D8 (second amendment of 2026-12-07) of add-decision-arbiter: a record's number counts from one
    def "a supersede number of #number is rejected with the number in the message"() {
        when:
        new Decision('veto', null, null, null, null, DecisionScope.TASK, number)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == "Decision.supersedes must be at least 1, was ${number}"

        where:
        number << [0, -1, Integer.MIN_VALUE]
    }

    // FR9, D8 (as amended 2026-12-07, task 5.3a) of add-decision-arbiter: a stage scope names its
    //     stage — the two fields are only true together, so the pair without a stage is refused
    def "a stage-scoped decision naming no stage (#stage) is refused"() {
        when:
        new Decision('plan wording', stage, 'claude@built-in', null, DecisionScope.STAGE)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Decision.stage must name a stage when the scope is stage'

        where:
        stage << [null, '', '  ']
    }

    // FR9, D8 of add-decision-arbiter: a stage scope with its stage is accepted; a task scope needs none
    def "a stage-scoped decision naming its stage is accepted, and a task-scoped one needs no stage"() {
        expect:
        new Decision('plan wording', 'plan', 'claude@built-in', null, DecisionScope.STAGE).stage() == 'plan'
        new Decision('everywhere', stage, 'tracker', null, DecisionScope.TASK).stage() == stage

        where:
        stage << [null, '', 'plan']
    }

    // FR7: decisions are values — equal content means equal decisions
    def "decisions with the same components are equal values"() {
        given: 'a shared timestamp'
        def when = Instant.parse('2026-07-16T10:15:30Z')

        expect: 'two independently constructed decisions with equal components are equal'
        new Decision('use X', 'build', 'alice', when, DecisionScope.TASK) ==
                new Decision('use X', 'build', 'alice', when, DecisionScope.TASK)
    }
}
