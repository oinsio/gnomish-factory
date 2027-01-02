package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.StageExit
import com.github.oinsio.gnomish.domain.pipeline.TransitionLimits

/**
 * The engine follows a passing round's signal (FR5, FR6 of add-signal-transitions; design D5, D7,
 * rows 2, 13 and 15 of its state table): the round's one commit carries the signal, the position the
 * rule chose, the signalled visit and the raised counts, and the run goes on at the stage that
 * position names, wherever in the pipeline it stands.
 */
class SignalledPassSpec extends SignalledPassSpecBase {

    // Scenario: pipeline/stage-transitions / A passing round with a signal goes to the rule's target
    // Scenario: pipeline/stage-engine / A signalled pass of an auto stage goes to the rule's target
    def "FR5, FR6, row 13: a signalled pass moves the run back to the rule's target, in a new visit at round zero"() {
        given: 'review asks for one revision, then passes with no signal'
        passes(null, 'needs-revision', null, null)

        when:
        def outcome = run(LAW)

        then: 'the run goes on at the earlier stage and then takes the ordinary exits'
        outcome instanceof TaskOutcome.Completed
        stagesRun() == [
            'implement',
            'review',
            'implement',
            'review'
        ]
        executor.requests*.attempt() == [0, 0, 0, 0]
        persistence.entries.size() == 4

        and: 'the round commit carries the signal, the target, the signalled visit and the counts together'
        def rule = new RuleRef('review', NEEDS_REVISION)
        def signalled = persistence.entries[1].state
        signalled.attempts().last().signal() == Optional.of(NEEDS_REVISION)
        signalled.attempts().last().visit() == 2
        signalled.position() == new Position.AtStage('implement')
        signalled.visit() == new StageVisit(3, VisitOpening.SIGNALLED, Optional.of(new EntryReason(rule, SignalSource.STAGE)))
        signalled.transitions() == TransitionCounts.recorded([signalled.visit()], 1)
        signalled.pendingSignal().isEmpty()

        and: 'the visit the signal opened starts with none of the earlier rounds'
        def redone = persistence.entries[2].state
        redone.attempts()*.stage() == ['implement']
        redone.attempts()*.visit() == [3]
        redone.attempts()*.signal() == [Optional.empty()]
        redone.visit() == new StageVisit(4, VisitOpening.ADVANCED)
    }

    // Scenario: pipeline/stage-transitions / A passing round with no signal takes the stage's exit
    def "FR5, row 2: a pass with no signal takes the stage's exit and counts no transition"() {
        given:
        passes(null, null)

        when:
        def outcome = run(LAW)

        then:
        stagesRun() == ['implement', 'review']
        (outcome as TaskOutcome.Completed).finalState().transitions() == TransitionCounts.none()
        persistence.entries*.state*.attempts()*.last()*.signal() == [Optional.empty()] * 2
        taken().isEmpty()
    }

    // D2: a side stage is reached by a rule only, and leaves by its own exit
    def "FR5: a signalled pass enters a side stage and the run leaves it by its declared exit"() {
        given:
        def definition = law([
            stage('implement', ['plan-invalid': 'revise-plan']),
            stage('review')
        ], [
            stage('revise-plan', [:], AdvancementMode.AUTO, new StageExit.ToStage('implement'))
        ])
        passes('plan-invalid', null, null, null)

        when:
        def outcome = run(definition)

        then:
        outcome instanceof TaskOutcome.Completed
        stagesRun() == [
            'implement',
            'revise-plan',
            'implement',
            'review'
        ]
    }

    def "FR5: a rule may lead back to its own stage: the next round is round zero of a new visit"() {
        given:
        passes('again', null)

        when:
        def outcome = run(law([
            stage('split', ['again': 'split'])
        ]))

        then:
        outcome instanceof TaskOutcome.Completed
        stagesRun() == ['split', 'split']
        executor.requests*.attempt() == [0, 0]
        persistence.entries*.state*.attempts()*.size() == [1, 1]
        persistence.entries*.state*.visit()*.number() == [2, 2]
    }

    // Scenario: pipeline/stage-engine / A signalled pass of a manual stage stops at the gate
    def "FR5, FR11, row 15: a signalled pass of a manual stage records the gate and the pending signal in one commit and pauses"() {
        given:
        def definition = law([
            stage('implement'),
            stage('review', ['needs-revision': 'implement'], AdvancementMode.MANUAL),
            stage('deliver')
        ])
        passes('needs-revision')

        when:
        def outcome = run(definition, StartStates.at('review'))

        then:
        outcome instanceof TaskOutcome.Paused
        outcome.passedStage() == 'review'
        persistence.entries*.state == [outcome.finalState()]
        outcome.finalState().position() == new Position.AwaitingApproval('review')
        outcome.finalState().pendingSignal() == Optional.of(new PendingSignal(NEEDS_REVISION, SignalSource.STAGE, []))

        and: 'nothing moved yet: the visit is the one that passed and no transition is counted'
        outcome.finalState().visit() == StageVisit.first()
        outcome.finalState().transitions() == TransitionCounts.none()
        outcome.finalState().attempts()*.signal() == [Optional.of(NEEDS_REVISION)]
        taken().isEmpty()

        when: 'a run starts from the returned state'
        def again = run(definition, outcome.finalState())

        then: 'it pauses again, the pending signal kept, and runs nothing'
        (again as TaskOutcome.Paused).finalState() == outcome.finalState()
        stagesRun() == ['review']
    }

    // Row 14; the limits, the report and the pickup are RefusedTransitionSpec's
    def "FR7: a transition a limit refuses is recorded with its round, not followed, and ends the run"() {
        given:
        passes('needs-revision', null, 'needs-revision')

        when:
        def outcome = run(law(LAW.stages(), [], new TransitionLimits(1, 15)), StartStates.at('review'))

        then: 'the refused round is committed at its stage and no stage runs after it'
        outcome instanceof TaskOutcome.Escalated
        outcome.report() instanceof EscalationReport.TransitionStopped
        stagesRun() == [
            'review',
            'implement',
            'review'
        ]
        persistence.entries.size() == 3
        persistence.entries.last().state == outcome.finalState()
        outcome.finalState().position() == new Position.AtStage('review')
        taken().size() == 1
    }
}
