package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant

/**
 * The engine's one NeedsDecision transition (FR4, FR5, FR6, NFR-O1 of add-decision-arbiter; design D1,
 * D7, D10, D12): a valid decision request on a stage with an arbiter is consulted; a decided consult
 * lands as a decision with the attempt-counter reset after the asking round's commit and the stage
 * continues briefed with it; a consult that cannot decide escalates the request as before with the
 * consult in the report; the consult's usage is a {@code decision} participant of the asking round.
 */
class DecisionTransitionSpec extends DecisionTransitionSpecBase {

    static final Instant AT = Instant.parse('2026-12-06T10:00:00Z')

    // FR4, FR5, D1, D12: decided → the round committed, then the decision with its reset, then the next round
    // Scenario: pipeline/stage-engine / Decided verdict continues the stage
    // Scenario: pipeline/decision-arbiter / Verdict selects an enumerated option
    def "FR5: a decided consult records the decision with the reset and the stage continues briefed with it"() {
        given: 'a round that asks, an arbiter that decides, then a round that passes'
        executor.scripted << asks() << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])
        arbiter.outcomes << decided()

        when:
        def outcome = run(pipeline(stage('plan')))

        then: 'the arbiter was consulted once, on the request, after the asking round was not yet committed'
        arbiter.consults.size() == 1
        def (round, request, persistedAtConsult) = arbiter.consults[0]
        request.question().forLog() == 'Keep the old endpoint?'
        request.options().gnome()*.forLog() == ['keep it', 'remove it']
        round.stage().name() == 'plan'
        round.workspace().is(WORKSPACE)
        round.context() == CONTEXT
        persistedAtConsult == 0

        and: 'the decision was recorded once, after the asking round was committed, with the stage reset'
        arbiter.recorded.size() == 1
        def recorded = arbiter.recorded[0]
        recorded.taskId == 'TASK-1'
        recorded.persisted == 1
        recorded.reset == persistence.entries[0].state.decided()

        and: 'the decision is the chosen option with its rationale, authored by the consult executor, answering the request'
        Decision decision = recorded.decision
        decision.body() == 'keep it\n\nRationale: rule 1'
        decision.stage() == 'plan'
        decision.author() == 'claude'
        decision.time() == Instant.parse('2026-12-06T10:00:00Z')
        decision.answers() == new EscalationReport.DecisionNeeded(request.question(), request.options())

        and: 'the asking round was committed with the consult on its stop, the decision built from that record'
        persistence.entries[0].state.attempts()[0].stop() == request.consulted(new RecordedConsult('claude', DecisionScope.TASK, AT,
                new RecordedConsult.Decided(new ConsultOption.Gnome(UntrustedText.agent('keep it')), UntrustedText.agent('rule 1')), []))
        decision == DecisionBuilder.consulted('plan', persistence.entries[0].state.attempts()[0].stop() as Stop.DecisionNeeded).get()

        and: 'the next round is briefed with the decision and numbered from the reset'
        executor.requests.size() == 2
        executor.requests[1].context().decisions() == [decision]
        executor.requests[1].attempt() == 0

        and: 'the stage completed from the reset state'
        outcome instanceof TaskOutcome.Completed
        persistence.entries.size() == 2
        persistence.entries[1].state.attempts().size() == 1
    }

    // FR6, D1: cannot-decide → today's escalation, the consult's outcome beside the gnome's question
    // Scenario: pipeline/stage-engine / cannot-decide escalates with analysis
    def "FR6: a consult that cannot decide escalates the request with the arbiter's reason and records nothing"() {
        given:
        executor.scripted << asks()
        def cannot = new ConsultOutcome.CannotDecide(UntrustedText.agent('no rule covers it'), CONSULT_USAGE, [])
        arbiter.outcomes << cannot

        when:
        def outcome = run(pipeline(stage('plan')))

        then:
        outcome instanceof TaskOutcome.Escalated
        def report = outcome.report() as EscalationReport.DecisionNeeded
        report.question().forLog() == 'Keep the old endpoint?'
        report.options().gnome()*.forLog() == ['keep it', 'remove it']
        report.consults() == [
            new RecordedConsult('claude', DecisionScope.TASK, AT, new RecordedConsult.CannotDecide(cannot.reason()), [])
        ]

        and: 'the report is the one the committed stop raises, the consult recorded on it (D12)'
        def committed = persistence.entries[0].state.attempts()[0].stop() as Stop.DecisionNeeded
        committed.consult() == report.consults()[0]
        StopEscalation.of(committed).get() == report

        and: 'the round is recorded unburned, no decision is recorded and no next round runs'
        outcome.finalState().attemptsUsed() == 0
        outcome.finalState().attempts().size() == 1
        persistence.entries.size() == 1
        arbiter.recorded.isEmpty()
        executor.requests.size() == 1
    }

    // FR6, NFR-R2: cannot-consult escalates like cannot-decide (the retry policy is task 4.3's)
    def "FR6: a consult that cannot be consulted escalates the request with the failure in its history"() {
        given:
        executor.scripted << asks()
        def failed = new ConsultOutcome.CannotConsult(UntrustedText.factory('transport error'), ExecutorUsage.none(), [])
        arbiter.outcomes << failed

        when:
        def outcome = run(pipeline(stage('plan')))

        then:
        (outcome.report() as EscalationReport.DecisionNeeded).consults() == [
            new RecordedConsult('claude', DecisionScope.TASK, AT, new RecordedConsult.CannotConsult(failed.reason()), [])
        ]
        (persistence.entries[0].state.attempts()[0].stop() as Stop.DecisionNeeded).consult() ==
                (outcome.report() as EscalationReport.DecisionNeeded).consults()[0]
        arbiter.recorded.isEmpty()
    }

    // NFR-R2: a consult that throws is one that could not be consulted; the asking round stays recorded
    def "NFR-R2: a consult that throws escalates as cannot-consult carrying the failure, the round recorded"() {
        given:
        executor.scripted << asks()
        arbiter.outcomes << new IllegalStateException('registry has no such entry')

        when:
        def outcome = run(pipeline(stage('plan')))

        then:
        def report = outcome.report() as EscalationReport.DecisionNeeded
        report.consults().size() == 1
        def failed = report.consults()[0].outcome() as RecordedConsult.CannotConsult
        failed.reason().contains('registry has no such entry')
        outcome.finalState().attempts()[0].usage()[1] == Participants.decision('claude', ExecutorUsage.none())
        persistence.entries.size() == 1
        outcome.finalState().attempts()[0].usage()*.role() == [
            ExecutorRole.TRANSFORM,
            ExecutorRole.DECISION
        ]
    }

    // NFR-O1, D10: the consult's usage is the asking round's decision participant, folded with it
    // Scenario: pipeline/decision-arbiter / Usage reaches the usage report
    def "NFR-O1: the consult's usage joins the asking round as a decision participant, folded into the totals"() {
        given:
        executor.scripted << asks()
        arbiter.outcomes << new ConsultOutcome.CannotDecide(UntrustedText.agent('no rule'), CONSULT_USAGE, [])

        when:
        def outcome = run(pipeline(stage('plan')))

        then: 'the round carries its transform entry, then the consult executor\'s decision entry'
        def round = outcome.finalState().attempts()[0]
        round.usage().size() == 2
        round.usage()[1] == Participants.decision('claude', CONSULT_USAGE)

        and: 'the one fold counted it under the decision role'
        outcome.finalState().totals().byRole()[ExecutorRole.DECISION] == ['opus': new TokenUsage(120, 30, 0, 0)]
    }

    // FR5: the decision reaches every later stage of the run, as a resume would read it from the branch
    def "FR5: a decision made in one stage briefs the rounds of the next stage"() {
        given:
        executor.scripted << asks() << completed() << completed()
        builtinRunner.scripted << new Verdict.Pass(null, []) << new Verdict.Pass(null, [])
        arbiter.outcomes << decided(null)

        when:
        def outcome = run(pipeline(stage('plan'), stage('build')))

        then:
        outcome instanceof TaskOutcome.Completed
        executor.requests[2].stage().name() == 'build'
        executor.requests[2].context().decisions()*.body() == ['keep it']
    }
}
