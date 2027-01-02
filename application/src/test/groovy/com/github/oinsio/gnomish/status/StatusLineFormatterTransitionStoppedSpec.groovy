package com.github.oinsio.gnomish.status

import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.ResultLevel
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.VerdictAnswer
import com.github.oinsio.gnomish.domain.engine.fake.SignalFindings
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * The status text's escalation line of a stopped transition (design D11 of add-signal-transitions):
 * the rule's stage and signal, the reason and the limit, on one line, with the repeated findings of a
 * stop for no progress under it.
 *
 * <p>Implements FR7, FR14 of add-signal-transitions (task 3.3).
 */
class StatusLineFormatterTransitionStoppedSpec extends Specification {

    def "a stopped transition's line names the rule, the reason and the limit: #reason"() {
        given:
        def stopped = new EscalationReport.TransitionStopped(new RuleRef('review', new Signal('needs-revision')), reason, limit, [], findings)

        expect:
        StatusLineFormatter.escalationLine(stopped, ReportPlane.CONSOLE) == expected

        where:
        reason | limit | findings || expected
        EscalationReport.TransitionStopped.Reason.RULE_LIMIT | 5 | [] || 'transition stopped: stage review, signal needs-revision, rule limit 5'
        EscalationReport.TransitionStopped.Reason.TASK_LIMIT | 15 | [] || 'transition stopped: stage review, signal needs-revision, task limit 15'
        EscalationReport.TransitionStopped.Reason.NO_PROGRESS | 3 | SignalFindings.TWO || 'transition stopped: stage review, signal needs-revision, no progress, limit 3'
    }

    def "a stage name leaves through the plane: a mention is broken in a tracker comment, the signal beside it unchanged"() {
        given:
        def stopped = new EscalationReport.TransitionStopped(new RuleRef('@team', new Signal('ask-ops')),
                EscalationReport.TransitionStopped.Reason.RULE_LIMIT, 1, [])

        expect:
        !StatusLineFormatter.escalationLine(stopped, ReportPlane.COMMENT).contains('@team')
        StatusLineFormatter.escalationLine(stopped, ReportPlane.COMMENT).contains(', signal ask-ops,')
    }

    def "FR14: the status names under the escalation each finding a stop for no progress repeats, on one line each"() {
        given:
        def hostile = new VerdictAnswer.Result(ResultLevel.ERROR, new Finding('bad\nLast escalation: none', null, null),
                SignalFindings.BLOCKING.fingerprint())
        def stopped = new EscalationReport.TransitionStopped(new RuleRef('review', new Signal('needs-revision')),
                EscalationReport.TransitionStopped.Reason.NO_PROGRESS, 3, [], [
                    SignalFindings.BLOCKING,
                    hostile
                ])
        def context = new TaskContext('PROJ-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), [])

        when:
        def text = new StatusTextRenderer(ReportPlane.CONSOLE).renderFull(
                StatusReport.build(context, StartStates.at('review'), LawReadings.NOT_READ, stopped, null, []))

        then:
        text.endsWith('Last escalation: transition stopped: stage review, signal needs-revision, no progress, limit 3\n' +
                '  repeated finding: load may answer null (src/Foo.java:12)\n' +
                '  repeated finding: bad\\nLast escalation: none\n')
    }
}
