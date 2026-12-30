package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.engine.fake.Replies
import com.github.oinsio.gnomish.domain.pipeline.DecisionsSection
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule

/**
 * The decision the entry reason names, by the number the visit recorded: its text while it stands, and
 * the decision that overruled it once one did (FR12, design D13 as amended of add-signal-transitions).
 * The decisions of a feature whose subject is their list are landed by the lifecycle writer of the
 * medium, as the resume paths hand them over.
 */
class EntryDecisionBriefingSpec extends EntryReasonFlowSpecBase {

    private static final String FENCE = '----- TASK DATA -----'
    private static final Signal NEEDS_REFACTOR = new Signal('needs-refactor')

    // Scenario: pipeline/stage-transitions / A decision of stage scope reaches the stage it opened
    def "FR12: on #medium, an arbiter's decision of the scope stage is told to the stage its signal opened"() {
        given: 'the arbiter of review chooses the option of its rule'
        def question = asking()
        scenario = 'arbiter-select-first'
        stages = [
            stage('build'),
            stage('review', [
                new TransitionRule(NEEDS_REFACTOR, 'implement', [SignalSource.ARBITER] as Set, OptionalInt.empty(), Optional.of('refactor'))
            ], new DecisionsSection(decisions.executor(), 'rules.md', 3, DecisionScope.STAGE)),
            stage('middle'),
            stage('implement'),
            stage('deliver')
        ]
        script([
            completedAnswer(),
            question.replace('patch', 'keep').replace('refactor', 'patch')
        ] + [completedAnswer()] * 2)

        when:
        def outcome = instance(medium, new RecordingEventListener(), null, 'box')

        then: 'its text stands in the reason, though no Decisions section of implement carries it'
        outcome instanceof TaskOutcome.Completed
        def body = contextAt(REGISTER).decisions().first().body()
        body.contains('rule 1 covers it')
        sections()[0..1] == ['', '']
        sections()[2].startsWith(HEADING + 'A signal sent the task to this stage.\n- signal: needs-refactor\n- source: arbiter\n- from stage: review\n')
        sections()[2].contains('Decision #1 gave the signal.')
        sections()[2].endsWith("\n${FENCE}\n${body}\n${FENCE}\n\n")
        briefings()[2].contains('=== Decisions ===\n(none)\n')
        sections()[3] == ''

        where:
        medium << MEDIA
    }

    // Scenario: pipeline/stage-transitions / A refused later decision with the same signal is not taken for the entry decision
    def "FR12: on #medium, the reason carries the decision whose signal was taken, not a later one a limit refused"() {
        given: 'the rule leads back to its own stage, once between two human acts'
        looping()
        applied(medium, new RunCommand.ArbiterDecided(said('build', 'rationale A', DecisionScope.TASK, NEEDS_REFACTOR), pipeline()))
        applied(medium, new RunCommand.ArbiterDecided(said('build', 'rationale B', DecisionScope.TASK, NEEDS_REFACTOR), pipeline()))
        assert stateAt(REGISTER).refusedTransition().present

        and: 'the park of the refusal, and a human\'s reply with no signal'
        parked(medium)
        applied(medium, Replies.returned(said('build', 'go on', DecisionScope.TASK), pipeline()))
        assert stateAt(REGISTER).visit().opening() == VisitOpening.DECIDED

        when:
        assert instance(medium, new RecordingEventListener(), null, 'box') instanceof TaskOutcome.Completed

        then:
        sections().size() == 1
        sections()[0].contains('Decision #1 gave the signal.')
        sections()[0].contains('\nrationale A\n')
        !sections()[0].contains('rationale B')

        where:
        medium << MEDIA
    }

    // Scenario: pipeline/stage-transitions / An overruled entry decision is named and not printed
    def "FR12: on #medium, a reply that overrules the entry decision is named in its place"() {
        given:
        looping()
        applied(medium, new RunCommand.ArbiterDecided(said('build', 'rationale A', DecisionScope.TASK, NEEDS_REFACTOR), pipeline()))
        parked(medium)
        applied(medium, Replies.returned(new Decision('Supersedes: #1\nleave it as it is', 'build', 'tracker', null, null,
                DecisionScope.TASK, 1), pipeline()))

        when:
        assert instance(medium, new RecordingEventListener(), null, 'box') instanceof TaskOutcome.Completed

        then: 'the overruled text reaches no part of the briefing'
        sections().size() == 1
        sections()[0].contains('Decision #1 gave the signal. Decision #2 overruled it')
        !briefings()[0].contains('rationale A')

        where:
        medium << MEDIA
    }

    /** One stage whose rule leads back to it, for the arbiter, once between two human acts. */
    private void looping() {
        script([completedAnswer()])
        stages = [
            stage('build', [
                new TransitionRule(NEEDS_REFACTOR, 'build', [SignalSource.ARBITER] as Set, OptionalInt.of(1), Optional.of('refactor'))
            ])
        ]
    }
}
