package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import com.github.oinsio.gnomish.untrustedtext.UntrustedText

/**
 * The kill windows of an arbiter's choice of the law's option (rows 17 and 18 of
 * add-signal-transitions' state table; design D7, D11; FR7, FR9, FR15, NFR-R1, NFR-R2): a pickup
 * after the asking round's commit rolls the recorded choice forward, and one after the decision
 * commit goes on from it. Neither consults again, and none decides twice.
 */
class ArbiterLawOptionResumeSpec extends ArbiterLawOptionSpecBase {

    // Window 1: the asking round is committed with its consult, the decision is not.
    def "NFR-R1: a pickup of the recorded choice takes the transition the live run would have taken, and runs the target stage"() {
        given:
        def frozen = killedBeforeDecision(LAW, StartStates.at('implement'))
        forget()
        passes(2)

        when:
        def outcome = run(LAW, frozen)

        then: 'the recorded list is the one that was offered'
        (frozen.attempts().last().stop() as Stop.DecisionNeeded).options().law() == [LAW_OPTION]

        and:
        arbiter.consults.isEmpty()
        arbiter.recorded.size() == 1
        (arbiter.recorded[0].decision as Decision).signal() == Optional.of(PLAN_INVALID)
        (arbiter.recorded[0].reset as TaskState).visit() == signalled(2)

        and:
        outcome instanceof TaskOutcome.Completed
        executor.requests*.stage()*.name() == ['plan', 'implement']
        taken().size() == 1
    }

    def "NFR-R1: a pickup of a recorded choice at a spent limit records the decision once and raises the stopped transition"() {
        given:
        def frozen = killedBeforeDecision(law(1), atImplement(1))
        forget()

        when:
        def outcome = run(law(1), frozen)

        then:
        stopped(outcome).rule() == RULE
        arbiter.consults.isEmpty()
        arbiter.recorded.size() == 1
        executor.requests.isEmpty()
        refused()*.source() == [SignalSource.ARBITER]
    }

    // Window 2: the decision commit landed with the refusal, the park did not.
    def "FR7, NFR-R2: a pickup after the decision commit of a refused choice raises the same stop, runs nothing, decides nothing and announces nothing"() {
        given:
        executor.scripted << asks()
        arbiter.outcomes << choosing(LAW_OPTION)
        def live = run(law(1), atImplement(1)) as TaskOutcome.Escalated
        def commits = persistence.entries.size()
        forget()

        when: 'two pickups in turn, each of which loses its park'
        def first = new Engine().run(law(1), live.finalContext(), live.finalState(), WORKSPACE, ports())
        def second = new Engine().run(law(1), live.finalContext(), first.finalState(), WORKSPACE, ports())

        then:
        live.report() instanceof EscalationReport.TransitionStopped
        first == live
        second == live
        executor.requests.isEmpty()
        arbiter.consults.isEmpty()
        arbiter.recorded.isEmpty()
        persistence.entries.size() == commits
        refused().isEmpty()
        taken().isEmpty()
    }

    // Scenario: git/git-task-persistence / A limit raised before the pickup lets the stage run
    // As for a round's signal: under a law that raised the limit nothing is refused, and the stage runs on.
    def "FR7: a pickup of a refused choice under a law that raised the limit runs the stage again with the decision, which is not made twice"() {
        given:
        executor.scripted << asks()
        arbiter.outcomes << choosing(LAW_OPTION)
        def live = run(law(1), atImplement(1)) as TaskOutcome.Escalated
        forget()
        passes(1)

        when:
        def outcome = new Engine().run(law(3), live.finalContext(), live.finalState(), WORKSPACE, ports())

        then:
        outcome instanceof TaskOutcome.Completed
        executor.requests*.stage()*.name() == ['implement']
        executor.requests[0].context().decisions().size() == 1
        arbiter.recorded.isEmpty()
        arbiter.consults.isEmpty()
        taken().isEmpty()
        outcome.finalState().transitions() == live.finalState().transitions()

        and: 'the round that ran removes the refusal'
        persistence.entries.last().state.refusedTransition().isEmpty()
    }

    def "FR15: a recorded choice whose rule #why is a mismatch naming the stage and the signal, and nothing runs: #window"() {
        given:
        def state = frozen.call(this) as TaskState
        forget()
        def commits = persistence.entries.size()

        when:
        def first = run(now, state)
        def second = run(now, first.finalState())

        then:
        (first as TaskOutcome.Escalated).report() == new EscalationReport.PipelineMismatch(new MismatchCause.RuleGone(RULE))
        second == first
        executor.requests.isEmpty()
        arbiter.consults.isEmpty()
        arbiter.recorded.isEmpty()
        persistence.entries.size() == commits

        where:
        [[window, frozen], [why, now]] << [
            [
                [
                    'before the decision commit',
                    { ArbiterLawOptionResumeSpec it ->
                        it.killedBeforeDecision(law(1), atImplement(1))
                    }
                ],
                [
                    'after the decision commit of a refused choice',
                    { ArbiterLawOptionResumeSpec it ->
                        it.refusedAtLimit()
                    }
                ]
            ],
            [
                ['left the law', law([])],
                [
                    'no longer allows the arbiter',
                    law(1, [
                        SignalSource.STAGE,
                        SignalSource.HUMAN
                    ] as Set)
                ]
            ]
        ].combinations()
    }

    def "FR15: a recorded choice of the gnome's option rests on no rule"() {
        given:
        def frozen = killedBeforeDecision(LAW, StartStates.at('implement'), new ConsultOption.Gnome(UntrustedText.agent('keep it')))
        forget()
        passes(1)

        expect:
        run(law([]), frozen) instanceof TaskOutcome.Completed
        arbiter.recorded.size() == 1
    }

    private TaskState refusedAtLimit() {
        executor.scripted << asks()
        arbiter.outcomes << choosing(LAW_OPTION)
        run(law(1), atImplement(1)).finalState()
    }
}
