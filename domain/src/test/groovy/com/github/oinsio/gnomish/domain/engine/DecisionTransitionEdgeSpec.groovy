package com.github.oinsio.gnomish.domain.engine

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.port.DecisionRound
import com.github.oinsio.gnomish.domain.engine.port.DiskHeadroom
import com.github.oinsio.gnomish.domain.engine.port.DiskThresholds
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskRefusedException
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText

/**
 * The edges of the NeedsDecision transition (FR4, FR5, FR6, NFR-R1 of add-decision-arbiter; design
 * D1, D12): no arbiter or another stop routes exactly as before; a failed round commit consults no
 * further; a decision append that fails ends the run aborted with one ERROR; a run-ending refusal met in
 * the consult leaves the engine as itself (FR4, D3 of add-subscription-limit-gate).
 */
class DecisionTransitionEdgeSpec extends DecisionTransitionSpecBase {

    // FR1, FR6: a stage with no decisions section is never consulted and escalates exactly as before
    // Scenario: pipeline/stage-engine / Undecidable choice
    def "FR6: a stage with no arbiter escalates the request at once, consulting nobody"() {
        given:
        executor.scripted << asks()

        when:
        def outcome = run(pipeline(stage('plan', null)))

        then:
        arbiter.consults.isEmpty()
        outcome.report() == new EscalationReport.DecisionNeeded(UntrustedText.agent('Keep the old endpoint?'),
                ConsultOptions.ofGnome([
                    UntrustedText.agent('keep it'),
                    UntrustedText.agent('remove it')
                ]))
        (outcome.report() as EscalationReport.DecisionNeeded).consults().isEmpty()
        outcome.finalState().attemptsUsed() == 0
        outcome.finalState().attempts()[0].usage()*.role() == [ExecutorRole.TRANSFORM]
    }

    // D1: only a decision request reaches the arbiter; a budget stop escalates as before
    def "D1: a budget stop on a stage with an arbiter is escalated without a consult"() {
        given:
        executor.scripted << limit()

        when:
        def outcome = run(pipeline(stage('plan')))

        then:
        arbiter.consults.isEmpty()
        outcome.report() instanceof EscalationReport.BudgetExhausted
        persistence.entries.size() == 1
    }

    // FR11 of add-stage-engine: a failed commit of the asking round aborts; no decision is recorded
    def "NFR-R1: a decided consult whose asking round fails to commit aborts and records no decision"() {
        given:
        executor.scripted << asks()
        arbiter.outcomes << decided()
        persistence.failOnCall = 1

        when:
        def outcome = run(pipeline(stage('plan')))

        then:
        outcome instanceof TaskOutcome.Aborted
        arbiter.recorded.isEmpty()
        executor.requests.size() == 1
    }

    // NFR-R1, D12: a decision the branch does not record is never acted on — the run aborts, one ERROR
    def "NFR-R1: a decision append that fails aborts the run at the asking round with one ERROR"() {
        given:
        executor.scripted << asks()
        arbiter.outcomes << decided()
        arbiter.recordFailure = new IllegalStateException('push refused')
        def logs = LogCaptureSupport.attach(RoundFailures, Level.WARN)

        when:
        def outcome = run(pipeline(stage('plan')))

        then:
        def aborted = outcome as TaskOutcome.Aborted
        aborted.failedAt() == new AttemptKey('TASK-1', 'plan', 0)
        aborted.cause().contains('push refused')
        aborted.finalState() == persistence.entries[0].state
        executor.requests.size() == 1

        and:
        logs.list.size() == 1
        logs.list[0].level == Level.ERROR
        logs.list[0].formattedMessage.startsWith(OperatorEvent.DECISION_RECORD_FAILED.head())

        cleanup:
        logs.detach()
    }

    // FR4, D2: the run with no arbiter bound consults the Local Default, which cannot consult
    def "FR4: a stage with an arbiter on a run with no arbiter bound escalates naming that none is bound"() {
        given:
        executor.scripted << asks()

        when:
        def outcome = new Engine().run(pipeline(stage('plan')), CONTEXT, StartStates.at('plan'), WORKSPACE,
                new EnginePorts(ports().executor(), listener, persistence, ports().time(), ports().attemptDelivery(),
                ports().describedExecutors(), ports().roundIdentity(), ports().pendingBounds(), ports().chainEnd(),
                ports().diskProbe(), DecisionRound.none()))

        then:
        def consult = (outcome.report() as EscalationReport.DecisionNeeded).consults()[0].outcome() as RecordedConsult.CannotConsult
        consult.reason().forLog() == DecisionRound.NO_ARBITER
    }

    // FR4, D3 of add-subscription-limit-gate: a run-ending refusal met in the consult is the run's, not a
    // consult that could not be consulted — nothing is recorded, nothing escalated
    def "FR4: a consult that meets a run-ending refusal leaves the engine with the refusal, the round unrecorded"() {
        given:
        executor.scripted << asks()
        def refused = new RuntimeDiskRefusedException(new DiskHeadroom(1, 1000, 1, 1000, DiskThresholds.DEFAULTS))
        arbiter.outcomes << refused

        when:
        run(pipeline(stage('plan')))

        then:
        def thrown = thrown(RuntimeDiskRefusedException)
        thrown.is(refused)
        persistence.entries.isEmpty()
        arbiter.recorded.isEmpty()
    }
}
