package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.untrustedtext.UntrustedText

/**
 * FR8, FR9, D15 of add-decision-arbiter: every outcome the engine returns carries the context the run
 * ended with — the context it started with plus every decision an arbiter made during the run — on
 * every variant and every path that ends a run after a decision, so an exit reads the run's own
 * decisions from the outcome.
 */
class DecisionOutcomeContextSpec extends DecisionTransitionSpecBase {

    def "D15: a run that completes after a decided consult ends with the decision in its context"() {
        given:
        executor.scripted << asks() << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])
        arbiter.outcomes << decided()

        when:
        def outcome = run(pipeline(stage('plan'))) as TaskOutcome.Completed

        then:
        outcome.finalContext() == CONTEXT.withDecision(arbiter.recorded[0].decision as Decision)
    }

    def "D15: a run that pauses at a gate after a decided consult ends with the decision in its context"() {
        given:
        executor.scripted << asks() << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])
        arbiter.outcomes << decided()

        when:
        def outcome = run(pipeline(stageOf('plan', AdvancementMode.MANUAL, 5))) as TaskOutcome.Paused

        then:
        outcome.finalContext() == CONTEXT.withDecision(arbiter.recorded[0].decision as Decision)
        outcome.passedStage() == 'plan'
    }

    def "D15: a decision made in one stage rides the outcome of a run that completes in the next"() {
        given:
        executor.scripted << asks() << completed() << completed()
        builtinRunner.scripted << new Verdict.Pass(null, []) << new Verdict.Pass(null, [])
        arbiter.outcomes << decided()

        when:
        def outcome = run(pipeline(stage('plan'), stage('build', null))) as TaskOutcome.Completed

        then:
        outcome.finalContext().decisions() == [arbiter.recorded[0].decision]
    }

    def "D15: an escalation after a decided consult carries the decision — #kind"() {
        given:
        executor.scripted << asks() << second
        if (verdict != null) {
            builtinRunner.scripted << verdict
        }
        arbiter.outcomes << decided() << new ConsultOutcome.CannotDecide(UntrustedText.agent('no rule'), CONSULT_USAGE, [])

        when:
        def outcome = run(pipeline(stageOf('plan', AdvancementMode.AUTO, 1))) as TaskOutcome.Escalated

        then:
        outcome.finalContext() == CONTEXT.withDecision(arbiter.recorded[0].decision as Decision)
        outcome.report().getClass() == report

        where:
        kind | second | verdict | report
        'the second consult cannot decide' | asks() | null | EscalationReport.DecisionNeeded
        'the next round cannot be verified' | completed() | new Verdict.CannotVerify(UntrustedText.subprocess('gone'), UntrustedText.subprocess('')) | EscalationReport.CannotVerify
        'the next round exhausts the stage' | completed() | new Verdict.Fail([]) | EscalationReport.AttemptsExhausted
    }

    def "D15: a persist that fails after a decided consult aborts with the decision in the context"() {
        given:
        executor.scripted << asks() << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])
        arbiter.outcomes << decided()
        persistence.failOnCall = 2

        when:
        def outcome = run(pipeline(stage('plan'))) as TaskOutcome.Aborted

        then:
        outcome.finalContext() == CONTEXT.withDecision(arbiter.recorded[0].decision as Decision)
    }

    def "D15: a decision append that fails aborts with the context the run held, the decision not in it"() {
        given:
        executor.scripted << asks()
        arbiter.outcomes << decided()
        arbiter.recordFailure = new IllegalStateException('push refused')

        when:
        def outcome = run(pipeline(stage('plan'))) as TaskOutcome.Aborted

        then:
        outcome.finalContext() == CONTEXT
    }

    private static StageDefinition stageOf(String name, AdvancementMode advancement, int attemptLimit) {
        new StageDefinition(name, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [
            VerifyChecks.builtin('files_exist', [:])
        ], new AutonomyLimits(attemptLimit), advancement, false, DECISIONS)
    }
}
