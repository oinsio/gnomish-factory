package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.pipeline.DecisionsSection
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant

/**
 * The consult budget is an engine wall (FR6, NFR-C1 of add-decision-arbiter; design D12): a stage whose
 * state records {@code maxDecisions} consults is not consulted again, and the request parks with the
 * spent cap and the stage arbiter's recorded decisions; every recorded consult — decided or not —
 * spends the budget in the state its asking round commits, and the decision's reset carries the count.
 */
class DecisionCapSpec extends DecisionTransitionSpecBase {

    static DecisionsSection cap(int max) {
        new DecisionsSection(new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'opus', [:]), 'rules.md', max)
    }

    static Decision decision(String body, String stage, String author) {
        new Decision(body, stage, author, Instant.EPOCH)
    }

    static TaskState consultedAlready(int consults) {
        new TaskState(new Position.AtStage('plan'), 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], consults)
    }

    // NFR-C1, FR6: a request arriving with the cap spent parks with no consult, the cap and the history named
    // Scenario: pipeline/decision-arbiter / Cap exhaustion parks
    def "NFR-C1: a request after maxDecisions recorded consults parks with the cap and the history, no consult"() {
        given: 'a stage of cap 2 whose state records two consults, one of which decided'
        executor.scripted << asks()
        def arbiterDecided = decision('keep it', 'plan', 'claude')
        def context = new TaskContext('TASK-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), [
            arbiterDecided,
            decision('drop it', 'plan', 'operator'),
            decision('later', 'build', 'claude')
        ])
        def definition = pipeline(stage('plan', cap(2)))

        when:
        def outcome = new Engine().run(definition, context, consultedAlready(2), WORKSPACE, ports())

        then: 'no consult and no decision'
        arbiter.consults.isEmpty()
        arbiter.recorded.isEmpty()

        and: 'the request escalates with the spent cap and the arbiter\'s recorded decisions of the stage'
        outcome instanceof TaskOutcome.Escalated
        def report = outcome.report() as EscalationReport.DecisionNeeded
        report.question().forLog() == 'Keep the old endpoint?'
        report.consults().isEmpty()
        report.capReached() == new DecisionCapReached(2, [arbiterDecided])

        and: 'the asking round is recorded unburned with no decision participant, and the count is unchanged'
        persistence.entries.size() == 1
        outcome.finalState().attemptsUsed() == 0
        outcome.finalState().attempts()[0].usage()*.role() == [ExecutorRole.TRANSFORM]
        outcome.finalState().consultsUsed() == 2
    }

    // NFR-C1: one consult short of the cap still consults
    def "NFR-C1: a stage one consult short of its cap is consulted"() {
        given:
        executor.scripted << asks()
        arbiter.outcomes << new ConsultOutcome.CannotDecide(UntrustedText.agent('no rule'), CONSULT_USAGE)

        when:
        def outcome = new Engine().run(pipeline(stage('plan', cap(2))), CONTEXT, consultedAlready(1), WORKSPACE, ports())

        then:
        arbiter.consults.size() == 1
        (outcome.report() as EscalationReport.DecisionNeeded).capReached() == null
        outcome.finalState().consultsUsed() == 2
    }

    // NFR-C1, D12: a recorded consult spends the budget whatever it answered, in the asking round's commit
    def "NFR-C1: a consult that #answered is counted in the state its asking round commits"() {
        given:
        executor.scripted << asks()
        arbiter.outcomes << answer

        when:
        def outcome = run(pipeline(stage('plan')))

        then:
        persistence.entries.size() == 1
        persistence.entries[0].state.consultsUsed() == 1
        outcome.finalState().consultsUsed() == 1

        where:
        answered | answer
        'could not decide' | new ConsultOutcome.CannotDecide(UntrustedText.agent('no rule'), CONSULT_USAGE)
        'could not consult'| new ConsultOutcome.CannotConsult(UntrustedText.factory('transport error'), ExecutorUsage.none())
        'threw' | new IllegalStateException('registry has no such entry')
    }

    // D12, NFR-C1: the decision's reset carries the count, so the cap still bounds the resets
    def "D12: the count survives the decision's attempt reset and the next request of the stage meets the cap"() {
        given: 'a stage of cap 1 whose gnome asks twice'
        executor.scripted << asks() << asks()
        arbiter.outcomes << decided()

        when:
        def outcome = run(pipeline(stage('plan', cap(1))))

        then: 'the one decision landed with a reset state that keeps the count'
        arbiter.consults.size() == 1
        arbiter.recorded.size() == 1
        TaskState reset = arbiter.recorded[0].reset
        reset.attemptsUsed() == 0
        reset.attempts().isEmpty()
        reset.consultsUsed() == 1

        and: 'the second request parks on the cap with the decision just made as its history'
        def report = outcome.report() as EscalationReport.DecisionNeeded
        report.capReached() == new DecisionCapReached(1, [
            arbiter.recorded[0].decision as Decision
        ])
        report.consults().isEmpty()
        outcome.finalState().consultsUsed() == 1
        persistence.entries*.state*.consultsUsed() == [1, 1]
    }

    // NFR-C1: the next stage starts with its own budget
    def "NFR-C1: a decision spent in one stage leaves the next stage's budget whole"() {
        given:
        executor.scripted << asks() << completed() << asks()
        builtinRunner.scripted << new Verdict.Pass(null, [])
        arbiter.outcomes << decided() << new ConsultOutcome.CannotDecide(UntrustedText.agent('no rule'), CONSULT_USAGE)

        when:
        def outcome = run(pipeline(stage('plan', cap(1)), stage('build', cap(1))))

        then:
        arbiter.consults.size() == 2
        outcome.finalState().position() == new Position.AtStage('build')
        outcome.finalState().consultsUsed() == 1
        (outcome.report() as EscalationReport.DecisionNeeded).capReached() == null
    }
}
