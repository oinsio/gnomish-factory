package com.github.oinsio.gnomish.domain.engine

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport

/**
 * The precheck's owner of a recorded {@code DecisionNeeded} stop (NFR-R1 of add-decision-arbiter;
 * design D12 as amended 2026-12-07): a run killed after the asking round's commit — before its
 * decision commit or its park — is resumed by {@link DecisionTransition#resumed}. A recorded decided
 * consult is rolled forward to the decision the live run would have recorded, with the consult count
 * as recorded and no consult; any other recorded outcome, and a request with none, re-raises the
 * report the live path raised. The frozen states are produced by the live engine itself, killed at
 * the decision append.
 */
class DecisionTransitionResumeSpec extends DecisionTransitionSpecBase {

    // Scenario: pipeline/decision-arbiter / Kill between the asking round and the decision commit
    def "NFR-R1: a pickup after a killed decision commit records the recorded decision, consults nothing and runs the next round"() {
        given: 'the asking round committed with its decided consult, the process killed at the decision commit'
        def frozen = killedAtDecisionCommit(stage('plan'), decided())
        def asked = frozen.attempts().last().stop() as Stop.DecisionNeeded

        and: 'the next round will pass'
        executor.scripted << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])

        when: 'the pickup runs from the recorded state'
        def outcome = run(pipeline(stage('plan')), frozen)

        then: 'nothing was consulted'
        arbiter.consults.isEmpty()

        and: 'the decision the record carries was recorded once, with the reset state and the count as recorded'
        arbiter.recorded.size() == 1
        arbiter.recorded[0].decision == DecisionBuilder.consulted('plan', asked).get()
        arbiter.recorded[0].reset == frozen.decided()
        arbiter.recorded[0].reset.consultsUsed() == 1
        arbiter.recorded[0].reset.attempts().isEmpty()

        and: 'the next round ran with the decision in its context, from the reset'
        executor.requests.size() == 2
        executor.requests[1].context().decisions() == [arbiter.recorded[0].decision]
        executor.requests[1].attempt() == 0
        outcome instanceof TaskOutcome.Completed
    }

    // NFR-O1, D17: the consult's event is the live path's alone; its log line is read in
    // application's ArbiterConsultLineSpec, which drives this transition with the real listener.
    def "NFR-O1: a pickup that continues from a recorded consult emits no consult event again"() {
        given: 'the live run consulted, emitted its one event and was killed at the decision commit'
        def frozen = killedAtDecisionCommit(stage('plan'), decided())
        assert listener.events.count {
            it instanceof EngineEvent.ArbiterConsulted
        } == 1
        executor.scripted << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])

        when: 'the pickup continues from the record'
        def outcome = run(pipeline(stage('plan')), frozen)

        then: 'the recorded decision was acted on, and the consult was not announced again'
        outcome instanceof TaskOutcome.Completed
        arbiter.recorded.size() == 1
        listener.events.count {
            it instanceof EngineEvent.ArbiterConsulted
        } == 1
    }

    // Scenario: pipeline/decision-arbiter / Kill after commit
    def "NFR-R1: a pickup after the decision commit consults nothing, records nothing more and runs the next round"() {
        given: 'the decision commit landed: its reset state, the decision in the context'
        def frozen = killedAtDecisionCommit(stage('plan'), decided())
        def decision = DecisionBuilder.consulted('plan', frozen.attempts().last().stop() as Stop.DecisionNeeded).get()
        executor.scripted << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])

        when:
        def outcome = new Engine().run(pipeline(stage('plan')), CONTEXT.withDecision(decision), frozen.decided(),
                WORKSPACE, ports())

        then:
        arbiter.consults.isEmpty()
        arbiter.recorded.isEmpty()
        executor.requests.size() == 2
        executor.requests[1].context().decisions() == [decision]
        outcome instanceof TaskOutcome.Completed
    }

    // NFR-R1: a decision the branch does not record is never acted on, on recovery as live
    def "NFR-R1: a rolled-forward decision whose append fails aborts at the recorded round with one ERROR"() {
        given:
        def frozen = killedAtDecisionCommit(stage('plan'), decided())
        arbiter.recordFailure = new IllegalStateException('push refused')
        def logs = LogCaptureSupport.attach(RoundFailures, Level.WARN)

        when:
        def outcome = run(pipeline(stage('plan')), frozen)

        then:
        def aborted = outcome as TaskOutcome.Aborted
        aborted.failedAt() == new AttemptKey('TASK-1', 'plan', 0)
        aborted.finalState() == frozen
        aborted.cause().contains('push refused')
        executor.requests.size() == 1
        arbiter.consults.isEmpty()

        and:
        logs.list.size() == 1
        logs.list[0].level == Level.ERROR
        logs.list[0].formattedMessage.startsWith(OperatorEvent.DECISION_RECORD_FAILED.head())

        cleanup:
        logs.detach()
    }

    // FR5 of add-stage-engine, D12: the stage is admitted from the decision's reset state, not the recorded one
    def "NFR-R1: a rolled-forward decision admits the stage from the reset state, a spent attempt limit no longer blocking"() {
        given: 'a recorded decided consult on a state whose attempt counter is spent'
        def frozen = killedAtDecisionCommit(stage('plan'), decided())
        def spent = new TaskState(frozen.position(), frozen.visit(), 5, frozen.attempts(), frozen.totals(),
                frozen.executorVersions(), [], frozen.consultsUsed())
        persistence.recorded(spent)
        executor.scripted << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])

        when:
        def outcome = run(pipeline(stage('plan')), spent)

        then: 'the decision consumed the request and reset the counter: the stage ran'
        arbiter.recorded.size() == 1
        outcome instanceof TaskOutcome.Completed
    }
}
