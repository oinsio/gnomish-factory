package com.github.oinsio.gnomish.app.take

import com.github.oinsio.gnomish.app.TerminalOutcomeRender
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.MismatchCause
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.status.ReportPlane
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * TakeOutcomeMapper: maps an engine TaskOutcome to the TakeResult that decides
 * which tracker-port call the take runner makes next (design D3). Covers the
 * three mapper-accepted TaskOutcome variants, the refusal of the fourth (Aborted,
 * owned by the abort path), and, for Escalated, all five EscalationReport kinds
 * and their exact ESCALATION/INFRA split — asserted both through map and on the
 * public parkReason split that TakeEscalationExit calls directly.
 *
 * Implements FR18, D2, D3 of add-tracker-port.
 */
class TakeOutcomeMapperSpec extends Specification {

    private static final TaskState STATE = StartStates.at('implement')

    // FR18, D3: Completed maps to Delivered, carrying the final state through unchanged
    def "a Completed outcome maps to Delivered"() {
        given: 'a Completed outcome'
        def outcome = new TaskOutcome.Completed(STATE, FinalContextFixture.ANY)

        when: 'it is mapped'
        def result = TakeOutcomeMapper.map(outcome)

        then: 'the result is Delivered, carrying the same final state'
        result instanceof TakeResult.Delivered
        (result as TakeResult.Delivered).finalState() == STATE
        !(result as TakeResult.Delivered).summary().isBlank()
    }

    // FR18, D3: Paused maps to AwaitingHuman(CHECKPOINT) — a manual pipeline pause
    def "a Paused outcome maps to AwaitingHuman with CHECKPOINT"() {
        given: 'a Paused outcome naming the stage that passed'
        def outcome = new TaskOutcome.Paused(STATE, FinalContextFixture.ANY, 'implement')

        when: 'it is mapped'
        def result = TakeOutcomeMapper.map(outcome)

        then: 'the result parks with CHECKPOINT and mentions the passed stage'
        result instanceof TakeResult.AwaitingHuman
        def awaiting = result as TakeResult.AwaitingHuman
        awaiting.finalState() == STATE
        awaiting.reason() == ParkReason.CHECKPOINT
        awaiting.report().contains('implement')
    }

    // FR18, D3: the five EscalationReport kinds split exactly into ESCALATION vs INFRA
    def "an Escalated outcome maps its report kind to the design D3 park reason"() {
        given: 'an Escalated outcome for one report kind'
        def outcome = new TaskOutcome.Escalated(STATE, FinalContextFixture.ANY, report)

        when: 'it is mapped'
        def result = TakeOutcomeMapper.map(outcome)

        then: 'the result parks with the D3-mandated reason'
        result instanceof TakeResult.AwaitingHuman
        def awaiting = result as TakeResult.AwaitingHuman
        awaiting.finalState() == STATE
        awaiting.reason() == expectedReason
        !awaiting.report().isBlank()

        and: 'the same split is what the public parkReason answers on its own'
        TakeOutcomeMapper.parkReason(report) == expectedReason

        where:
        report || expectedReason
        new EscalationReport.AttemptsExhausted(3) || ParkReason.ESCALATION
        new EscalationReport.DecisionNeeded(UntrustedText.agent('proceed?'), ConsultOptions.ofGnome([
            UntrustedText.agent('yes'),
            UntrustedText.agent('no')
        ])) || ParkReason.ESCALATION
        new EscalationReport.CannotVerify(new CheckRef(0, UntrustedText.manifest('tests')), UntrustedText.subprocess('timeout'), UntrustedText.subprocess('')) || ParkReason.INFRA
        new EscalationReport.CannotExecute(UntrustedText.subprocess('executor crashed'), []) || ParkReason.INFRA
        new EscalationReport.PipelineMismatch(new MismatchCause.StaleStage(UntrustedText.branchDocument('stale-stage'))) || ParkReason.INFRA
        // FR7 of define-executor-contract: a reached bound is resumed by the human's return
        new EscalationReport.BudgetExhausted(UntrustedText.agent('token bound 1000')) || ParkReason.ESCALATION
    }

    // FR18, D3: Aborted is refused outright rather than mapped — the abort path owns recordAbort
    // and the K-abort fuse, so a silent wrong TakeResult here would burn or skip that bookkeeping.
    def "an Aborted outcome is refused, never mapped to a TakeResult"() {
        given: 'an Aborted outcome for a persist failure'
        def outcome = new TaskOutcome.Aborted(
                STATE, FinalContextFixture.ANY, new AttemptKey('T-1', 'implement', 0), UntrustedText.subprocess('disk full'))

        when: 'it is mapped'
        TakeOutcomeMapper.map(outcome)

        then: 'the mapper refuses, naming the path that owns the abort instead'
        def refusal = thrown(UnsupportedOperationException)
        refusal.message.contains('Aborted')

        and: 'the refusal carries no captured failure detail into its message'
        !refusal.message.contains('disk full')
    }

    // FR7, design D8 of harden-untrusted-text-sinks: the park report is the escalation render, not
    // the record's own toString. A record's toString names its component fields — and for
    // CannotVerify one of those fields is the check's raw output, which reaches a human unfenced
    // and unsanitized that way, past the very fence the renderer puts around it.
    // Scenario: tracker/tracker-port / Adapter receives rendered text
    def "the park report carries no EscalationReport record toString shape — #kind"() {
        given:
        def outcome = new TaskOutcome.Escalated(STATE, FinalContextFixture.ANY, report)

        when:
        def awaiting = TakeOutcomeMapper.map(outcome) as TakeResult.AwaitingHuman

        then: 'no record rendering anywhere in the text'
        !(awaiting.report() =~ /[A-Za-z]+\[[a-zA-Z]+=/)
        !awaiting.report().startsWith('Escalated: ')

        and: 'it is the renderer\'s own text, word for word'
        awaiting.report() == TerminalOutcomeRender.renderEscalation(report, ReportPlane.COMMENT)

        where:
        kind | report
        'AttemptsExhausted' | new EscalationReport.AttemptsExhausted(3)
        'DecisionNeeded' | new EscalationReport.DecisionNeeded(UntrustedText.agent('proceed?'), ConsultOptions.ofGnome([
            UntrustedText.agent('yes'),
            UntrustedText.agent('no')
        ]))
        'CannotVerify' | new EscalationReport.CannotVerify(new CheckRef(0, UntrustedText.manifest('tests')), UntrustedText.subprocess('timeout'), UntrustedText.subprocess('raw output'))
        'CannotExecute' | new EscalationReport.CannotExecute(UntrustedText.subprocess('executor crashed'), [])
        'PipelineMismatch' | new EscalationReport.PipelineMismatch(new MismatchCause.StaleStage(UntrustedText.branchDocument('stale-stage')))
        'BudgetExhausted' | new EscalationReport.BudgetExhausted(UntrustedText.agent('token bound 1000'))
    }
}
