package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.untrustedtext.UntrustedText

/**
 * An arbiter's choice among the gnome's options and the law's, on the live path (rows 7, 17 and 18
 * of add-signal-transitions' state table; design D7, D8, D16; FR6, FR7, FR9): one typed list is
 * offered, recorded and reported, the law's option moves the task in the decision's own write, and a
 * spent limit records the decision and stops the run.
 */
class ArbiterLawOptionSpec extends ArbiterLawOptionSpecBase {

    static final List<UntrustedText> GNOMES = [
        UntrustedText.agent('keep it'),
        UntrustedText.agent('remove it')
    ]

    // Scenario: pipeline/decision-arbiter / The arbiter chooses the law's option and the task moves
    def "FR9, FR6: the arbiter chooses the law's option, and one write records the decision, the signalled visit and the target"() {
        given:
        executor.scripted << asks()
        arbiter.outcomes << choosing(LAW_OPTION)
        passes(1)
        executor.scripted << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])

        when:
        def outcome = run(LAW, StartStates.at('implement'))

        then: 'the decision is the law\'s text, gives the signal and says which options the law added'
        def decision = arbiter.recorded[0].decision as Decision
        arbiter.recorded.size() == 1
        decision.body() == OPTION + '\n\nRationale: rule 1'
        decision.signal() == Optional.of(PLAN_INVALID)
        decision.answers().options() == new ConsultOptions(GNOMES, [LAW_OPTION])

        and: 'the write that records it opens the signalled visit at the target and raises the counts'
        def moved = arbiter.recorded[0].reset as TaskState
        moved.position() == new Position.AtStage('plan')
        moved.visit() == signalled(2)
        moved.transitions() == TransitionCounts.recorded([signalled(2)], 1)
        moved.consultsUsed() == 0

        and: 'the run goes on at the target, briefed with the decision, and finishes'
        outcome instanceof TaskOutcome.Completed
        executor.requests*.stage()*.name() == [
            'implement',
            'plan',
            'implement'
        ]
        executor.requests[1].context().decisions() == [decision]

        and: 'the transition is announced once'
        taken() == [
            new EngineEvent.TransitionTaken('TASK-1', new EntryReason(RULE, SignalSource.ARBITER), 'plan', 2)
        ]
        refused().isEmpty()
    }

    // Scenario: pipeline/decision-arbiter / The arbiter chooses the gnome's option and the stage continues
    def "FR9: the arbiter chooses the gnome's option, and the stage continues with no transition"() {
        given:
        executor.scripted << asks()
        arbiter.outcomes << choosing(new ConsultOption.Gnome(GNOMES[0]))
        passes(1)

        when:
        def outcome = run(LAW, StartStates.at('implement'))

        then:
        outcome instanceof TaskOutcome.Completed
        def decision = arbiter.recorded[0].decision as Decision
        decision.body() == 'keep it\n\nRationale: rule 1'
        decision.signal() == Optional.empty()
        decision.answers().options().law() == [LAW_OPTION]

        and:
        def continued = arbiter.recorded[0].reset as TaskState
        continued.position() == new Position.AtStage('implement')
        continued.visit() == new StageVisit(2, VisitOpening.DECIDED)
        continued.transitions() == TransitionCounts.none()
        executor.requests*.stage()*.name() == ['implement', 'implement']
        taken().isEmpty()
    }

    // D16: the offered, the recorded and the reported list are one.
    def "FR9, UX3: the list the consult is offered is the list the round records and the report shows"() {
        given:
        executor.scripted << asks()
        arbiter.outcomes << new ConsultOutcome.CannotDecide(UntrustedText.agent('no rule covers it'), CONSULT_USAGE, [])

        when:
        def outcome = run(LAW, StartStates.at('implement')) as TaskOutcome.Escalated

        then:
        def offered = (arbiter.consults[0][1] as Stop.DecisionNeeded).options()
        offered == new ConsultOptions(GNOMES, [LAW_OPTION])
        (outcome.finalState().attempts().last().stop() as Stop.DecisionNeeded).options() == offered
        (outcome.report() as EscalationReport.DecisionNeeded).options() == offered

        and: 'the round is committed as it is reported'
        persistence.entries.last().state == outcome.finalState()
    }

    def "NFR-C1: a request the consult cap keeps from the arbiter is recorded and reported with the law's options"() {
        given:
        executor.scripted << asks()
        def spent = StartStates.at('implement')
        spent = new TaskState(spent.position(), spent.visit(), 0, [], spent.totals(), spent.executorVersions(), [], DECISIONS.maxDecisions())

        when:
        def outcome = run(LAW, spent) as TaskOutcome.Escalated

        then:
        arbiter.consults.isEmpty()
        def report = outcome.report() as EscalationReport.DecisionNeeded
        report.capReached() != null
        report.options() == new ConsultOptions(GNOMES, [LAW_OPTION])
        (outcome.finalState().attempts().last().stop() as Stop.DecisionNeeded).options() == report.options()
    }

    // Scenario: pipeline/decision-arbiter / A stage with no arbiter rule is consulted as before
    def "FR9: a consult at a stage with #what carries the request's options only"() {
        given:
        executor.scripted << asks()
        arbiter.outcomes << new ConsultOutcome.CannotDecide(UntrustedText.agent('no rule covers it'), CONSULT_USAGE, [])

        when:
        run(definition, StartStates.at('implement'))

        then:
        (arbiter.consults[0][1] as Stop.DecisionNeeded).options() == ConsultOptions.ofGnome(GNOMES)

        where:
        what | definition
        'no rule' | law([])
        'a rule for the stage and a human alone' | law(null, [
            SignalSource.STAGE,
            SignalSource.HUMAN
        ] as Set)
    }

    // With no arbiter there is no consult, so the law offers nothing to anyone.
    //     The load refuses such a law (ArbiterOptionRule); this is a definition built by hand.
    def "FR9: a stage that declares no arbiter reports the request as the gnome wrote it"() {
        given:
        executor.scripted << asks()

        when:
        def outcome = run(law(null, [SignalSource.ARBITER] as Set, null), StartStates.at('implement')) as TaskOutcome.Escalated

        then:
        (outcome.report() as EscalationReport.DecisionNeeded).options() == ConsultOptions.ofGnome(GNOMES)
        arbiter.consults.isEmpty()
    }

    // Scenario: pipeline/decision-arbiter / The arbiter's signal at a spent limit records the decision and parks
    def "FR7: the arbiter's choice of the law's option at a spent limit records the decision, holds the task and stops the run"() {
        given:
        def before = atImplement(1)
        executor.scripted << asks()
        arbiter.outcomes << choosing(LAW_OPTION)

        when:
        def outcome = run(law(1), before)

        then: 'the report names the rule, the limit and the transitions taken'
        stopped(outcome) == new EscalationReport.TransitionStopped(RULE, EscalationReport.TransitionStopped.Reason.RULE_LIMIT, 1, [signalled(2)])

        and: 'the decision is recorded, once, and the outcome carries it'
        arbiter.recorded.size() == 1
        outcome.finalContext().decisions() == [arbiter.recorded[0].decision]
        (arbiter.recorded[0].decision as Decision).signal() == Optional.of(PLAN_INVALID)

        and: 'the task stands where it asked, its counts and its rounds held, the refusal recorded with the decision'
        def state = outcome.finalState()
        state == arbiter.recorded[0].reset
        state.position() == before.position()
        state.visit() == before.visit()
        state.transitions() == before.transitions()
        state.attempts().size() == 1
        state.consultsUsed() == 1
        state.refusedTransition() == Optional.of(new RefusedSignal(new EntryReason(RULE, SignalSource.ARBITER), []))

        and: 'no round follows, and the refusal is announced once, after the round that asked'
        executor.requests.size() == 1
        taken().isEmpty()
        refused() == [
            new EngineEvent.TransitionRefused('TASK-1', new PositionChoice.Refused(RULE, PositionChoice.Limit.RULE, 1), SignalSource.ARBITER)
        ]
        listener.events.indexOf(refused()[0]) > listener.events.findLastIndexOf {
            it instanceof EngineEvent.AttemptFinished
        }
    }
}
