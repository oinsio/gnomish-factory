package com.github.oinsio.gnomish.app.take

import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.MismatchCause
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.TaskRun
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR9, FR12 of model-task-run-aggregate (design D8, part 3, "Two rules cannot disagree unseen"):
 * the return rule of the task run and the park reason of {@code take} are two rules with two
 * owners, {@link TaskRun#replyRequired} and {@link TakeOutcomeMapper#parkReason}. A kind for which
 * a bare return leaves its question open must park as {@code ESCALATION}: a kind that needed a reply
 * and parked as {@code INFRA} would be continued by {@code take} on the return alone and refused by
 * {@code run}.
 *
 * <p>The rows are the permitted subclasses of the sealed report, so a seventh kind has no sample
 * and fails the first feature until it is given one.
 *
 * <p>FR9, FR12 of model-task-run-aggregate; FR7 of add-signal-transitions (a stopped transition
 * needs a reply and parks as an escalation, design D11).
 */
class ReturnRuleParkReasonSpec extends Specification {

    /** One sample report per kind. */
    private static final List<EscalationReport> SAMPLES = [
        new EscalationReport.AttemptsExhausted(3),
        new EscalationReport.DecisionNeeded(UntrustedText.agent('which database?'), ConsultOptions.ofGnome([
            UntrustedText.agent('postgres'),
            UntrustedText.agent('sqlite')
        ])),
        new EscalationReport.CannotVerify(
        new CheckRef(0, UntrustedText.manifest('command:./gradlew test')),
        UntrustedText.subprocess('timeout'), UntrustedText.subprocess('trace')),
        new EscalationReport.CannotExecute(UntrustedText.subprocess('agent crashed'), []),
        new EscalationReport.PipelineMismatch(new MismatchCause.StaleStage(UntrustedText.branchDocument('stale-stage'))),
        new EscalationReport.BudgetExhausted(UntrustedText.agent('token bound 1000')),
        new EscalationReport.TransitionStopped(
        new RuleRef('review', new Signal('needs-revision')), EscalationReport.TransitionStopped.Reason.RULE_LIMIT, 5, []),
    ]

    def "the samples hold one report per escalation kind, and none other"() {
        expect:
        SAMPLES*.getClass() as Set == EscalationReport.permittedSubclasses as Set
        SAMPLES.size() == EscalationReport.permittedSubclasses.length
    }

    // Scenario: pipeline/stage-engine / A kind that needs a reply parks as an escalation
    // (FR11 of model-task-run-aggregate: the park reason has one owner, TakeOutcomeMapper.parkReason)
    def "FR9, D8: #kind needs a reply: #needsReply, so it parks as ESCALATION whenever it does"() {
        expect: 'a kind whose bare return leaves its question open parks as an escalation'
        !needsReply || TakeOutcomeMapper.parkReason(report) == ParkReason.ESCALATION

        where:
        report << SAMPLES
        kind = report.getClass().simpleName
        needsReply = TaskRun.replyRequired(report)
    }

    def "at least one kind needs a reply, so the feature above is not vacuous"() {
        expect:
        SAMPLES.any { TaskRun.replyRequired(it) }
    }

    // D11 of add-signal-transitions: a stopped transition is decided by a human
    def "a stopped transition needs a reply and parks as ESCALATION"() {
        given:
        def stopped = SAMPLES.find {
            it instanceof EscalationReport.TransitionStopped
        }

        expect:
        TaskRun.replyRequired(stopped)
        TakeOutcomeMapper.parkReason(stopped) == ParkReason.ESCALATION
    }
}
