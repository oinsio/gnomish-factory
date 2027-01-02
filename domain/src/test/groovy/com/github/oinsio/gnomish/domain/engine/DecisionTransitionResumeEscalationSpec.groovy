package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.DecisionsSection
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant

/**
 * The precheck's owner of a recorded {@code DecisionNeeded} stop whose consult did not decide, or that
 * carries none (NFR-R1, NFR-C1 of add-decision-arbiter; design D12 as amended 2026-12-07): a pickup
 * after a lost park re-raises, from the record, the very report the live path raised — the arbiter's
 * reason in its consult history, or the cap's report rebuilt from the recorded count and the frozen
 * law — consulting nothing and running no round.
 */
class DecisionTransitionResumeEscalationSpec extends DecisionTransitionSpecBase {

    // Scenario: pipeline/decision-arbiter / A lost park after an undecided consult keeps the arbiter's reason
    def "NFR-R1: a lost park after a consult that #kind re-raises the live report from the record, with nothing consulted"() {
        given: 'a live run whose consult answered so, its park lost after the asking round was committed'
        executor.scripted << asks()
        arbiter.outcomes << outcome
        def live = run(pipeline(stage('plan'))) as TaskOutcome.Escalated
        def frozen = persistence.entries.last().state
        def consults = arbiter.consults.size()

        when: 'the pickup runs from the recorded state'
        def resumed = run(pipeline(stage('plan')), frozen)

        then: 'the report is the live one, naming the arbiter\'s reason, and the state unchanged'
        resumed == new TaskOutcome.Escalated(frozen, CONTEXT, live.report())
        (live.report() as EscalationReport.DecisionNeeded).consults()[0].outcome().reason().forLog() == reason

        and: 'nothing was consulted, recorded or run'
        arbiter.consults.size() == consults
        arbiter.recorded.isEmpty()
        executor.requests.size() == 1
        persistence.entries.size() == 1

        where:
        kind | outcome | reason
        'could not decide' | new ConsultOutcome.CannotDecide(UntrustedText.agent('no rule covers it'), CONSULT_USAGE, []) | 'no rule covers it'
        'could not be consulted' | new ConsultOutcome.CannotConsult(UntrustedText.factory('transport error'), ExecutorUsage.none(), []) | 'transport error'
    }

    // NFR-C1, D12: a request recorded with no consult because the cap was spent re-raises the cap's report
    def "NFR-C1: a lost park after the cap was reached re-raises the cap's report from the recorded count and the law"() {
        given: 'a live run on a spent cap of one, the stage arbiter\'s earlier decision in the context'
        def earlier = new Decision('keep it', 'plan', 'claude', Instant.EPOCH, DecisionScope.TASK)
        def context = CONTEXT.withDecision(earlier)
        def definition = pipeline(stage('plan', capOf(1)))
        executor.scripted << asks()
        def spent = StartStates.inFirstVisit(new Position.AtStage('plan'), 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 1)
        def live = new Engine().run(definition, context, spent, WORKSPACE, ports()) as TaskOutcome.Escalated
        def frozen = persistence.entries.last().state

        when: 'the pickup runs from the recorded state'
        def resumed = new Engine().run(definition, context, frozen, WORKSPACE, ports())

        then: 'the cap report the live run raised, with the same history'
        (live.report() as EscalationReport.DecisionNeeded).capReached() == new DecisionCapReached(1, [earlier])
        resumed == new TaskOutcome.Escalated(frozen, context, live.report())
        arbiter.consults.isEmpty()
        executor.requests.size() == 1
    }

    // FR6 of make-checkpoint-gate-durable: a request recorded with no consult on a stage with budget left
    // re-raises the bare request, as before the arbiter
    def "NFR-R1: a request recorded with no consult and budget left re-raises the bare request"() {
        given:
        def asked = new Stop.DecisionNeeded(UntrustedText.agent('which db?'), ConsultOptions.ofGnome([UntrustedText.agent('pg')]))
        def frozen = StartStates.at('plan').recordUnburnedRound(
                AttemptRecords.identified('TASK-1', 'plan', null, 0, AttemptRecord.Result.DECISION_NEEDED, Instant.EPOCH, [],
                ExecutorUsage.none(), [], asked),
                ExecutorVersions.none())

        when:
        def outcome = run(pipeline(stage('plan')), frozen)

        then:
        outcome == new TaskOutcome.Escalated(frozen, CONTEXT, new EscalationReport.DecisionNeeded(asked.question(), asked.options()))
        arbiter.consults.isEmpty()
        executor.requests.isEmpty()
    }

    static DecisionsSection capOf(int max) {
        new DecisionsSection(new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'opus', [:]), 'rules.md', max, DecisionScope.TASK)
    }
}
