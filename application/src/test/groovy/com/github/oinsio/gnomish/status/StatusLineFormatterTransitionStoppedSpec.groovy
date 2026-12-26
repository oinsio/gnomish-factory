package com.github.oinsio.gnomish.status

import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.pipeline.Signal
import spock.lang.Specification

/**
 * The status text's escalation line of a stopped transition (design D11 of add-signal-transitions):
 * the rule's stage and signal, the reason and the limit, on one line.
 *
 * <p>Implements FR7 of add-signal-transitions (task 3.3).
 */
class StatusLineFormatterTransitionStoppedSpec extends Specification {

    def "a stopped transition's line names the rule, the reason and the limit: #reason"() {
        given:
        def stopped = new EscalationReport.TransitionStopped(new RuleRef('review', new Signal('needs-revision')), reason, limit, [])

        expect:
        StatusLineFormatter.escalationLine(stopped, ReportPlane.CONSOLE) == expected

        where:
        reason | limit || expected
        EscalationReport.TransitionStopped.Reason.RULE_LIMIT | 5 || 'transition stopped: stage review, signal needs-revision, rule limit 5'
        EscalationReport.TransitionStopped.Reason.TASK_LIMIT | 15 || 'transition stopped: stage review, signal needs-revision, task limit 15'
        EscalationReport.TransitionStopped.Reason.NO_PROGRESS | 3 || 'transition stopped: stage review, signal needs-revision, no progress, limit 3'
    }

    def "the law's names leave through the plane: a mention is broken in a tracker comment"() {
        given:
        def stopped = new EscalationReport.TransitionStopped(new RuleRef('@team', new Signal('@ops')),
                EscalationReport.TransitionStopped.Reason.RULE_LIMIT, 1, [])

        expect:
        !StatusLineFormatter.escalationLine(stopped, ReportPlane.COMMENT).contains('@team')
        !StatusLineFormatter.escalationLine(stopped, ReportPlane.COMMENT).contains('@ops')
    }
}
