package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.tracker.InstanceId
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.MismatchCause
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeRetries
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.status.ReportPlane
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * FR13, D12, UX3 of add-tracker-port (task 5.8): a fresh {@code Escalated} outcome must end the
 * take run identically with or without a TTY — park the task with its report, then exit with the
 * return-path message. {@link TakeEngineExecution} previously fell through to {@code
 * TakeOutcomeMapper}'s placeholder mapping without ever calling {@code tracker.park}; {@link
 * TakeEscalationExit} closes that gap.
 */
class TakeEscalationExitSpec extends Specification {

    static final TaskRef REF = new TaskRef('PROJ-1')
    static final InstanceId INSTANCE = new InstanceId('gnomish', 'ab12cd')
    static final TaskState STATE = StartStates.at('build')
    static final Instant AT = Instant.parse('2026-12-07T10:00:00Z')

    Tracker tracker = Mock()

    // FR13, D12: AttemptsExhausted parks for the task itself — ESCALATION reason; FR12, D16, UX3 of
    // model-task-run-aggregate: it needs no reply, so the return path says a reply is optional.
    // Scenario: tracker/tracker-take / Escalation ends the run
    // Scenario: tracker/tracker-take / The return path of a spent limit makes the reply optional
    def "exit parks #kind escalation as ESCALATION with the return path that makes a reply optional"() {
        given: 'the claim is still ours, so the pre-write guard lets the park through (FR7)'
        tracker.fetchTask(REF) >> TrackerTaskFixtures.taskWith(REF, new TrackerTaskState.Working(INSTANCE.value()))
        def escalated = new TaskOutcome.Escalated(STATE, FinalContextFixture.ANY, escalationReport)

        when:
        def result = TakeEscalationExit.exit(escalated, TrackerTaskFixtures.orderFor(REF, tracker, INSTANCE), VirtualTimeRetries.terminalWrite())

        then:
        1 * tracker.park(REF, ParkReason.ESCALATION, { String report ->
            report.contains(rendered) &&
            report.endsWith(EscalationParkComment.REPLY_OPTIONAL_RETURN_PATH) &&
            !report.contains(EscalationParkComment.REPLY_REQUIRED_RETURN_PATH)
        })

        and:
        result instanceof TakeResult.AwaitingHuman
        def awaiting = result as TakeResult.AwaitingHuman
        awaiting.reason() == ParkReason.ESCALATION
        awaiting.finalState() == STATE
        awaiting.report().contains(rendered)
        awaiting.report().endsWith(EscalationParkComment.REPLY_OPTIONAL_RETURN_PATH)

        where:
        kind | escalationReport | rendered
        'AttemptsExhausted' | new EscalationReport.AttemptsExhausted(3) | 'Attempt limit (3) reached'
        'BudgetExhausted' | new EscalationReport.BudgetExhausted(UntrustedText.agent('token bound 1000')) | 'token bound 1000'
    }

    // FR13, D12, UX3: DecisionNeeded's report must also carry the rendered question/options text;
    // FR12, D16, UX3 of model-task-run-aggregate: a question requires a reply, and the return path says so.
    // Scenario: tracker/tracker-take / Escalation ends the run
    // Scenario: tracker/tracker-take / The return path of a question asks for a reply
    def "exit parks DecisionNeeded escalation as ESCALATION with the rendered question and a reply-and-return report"() {
        given:
        tracker.fetchTask(REF) >> TrackerTaskFixtures.taskWith(REF, new TrackerTaskState.Working(INSTANCE.value()))
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('Which approach?'), ConsultOptions.ofGnome([
            UntrustedText.agent('A'),
            UntrustedText.agent('B')
        ]))
        def escalated = new TaskOutcome.Escalated(STATE, FinalContextFixture.ANY, report)

        when:
        def result = TakeEscalationExit.exit(escalated, TrackerTaskFixtures.orderFor(REF, tracker, INSTANCE), VirtualTimeRetries.terminalWrite())

        then:
        1 * tracker.park(REF, ParkReason.ESCALATION, { String r ->
            r.contains('Which approach?') &&
            r.contains('A') && r.contains('B') &&
            r.endsWith(EscalationParkComment.REPLY_REQUIRED_RETURN_PATH)
        })

        and:
        (result as TakeResult.AwaitingHuman).reason() == ParkReason.ESCALATION
    }

    // D11 of add-signal-transitions: the fresh park names the signals a reply may give, read from the order's law
    def "FR7 of add-signal-transitions: a stopped transition parks as ESCALATION with its transitions, the Signal: lines and the reply-required path"() {
        given:
        tracker.fetchTask(REF) >> TrackerTaskFixtures.taskWith(REF, new TrackerTaskState.Working(INSTANCE.value()))
        def escalated = new TaskOutcome.Escalated(STATE, FinalContextFixture.ANY, TransitionStoppedRenderSpec.STOPPED)

        when:
        def result = TakeEscalationExit.exit(escalated,
                TrackerTaskFixtures.orderFor(REF, tracker, INSTANCE, TransitionStoppedRenderSpec.LAW), VirtualTimeRetries.terminalWrite())

        then:
        1 * tracker.park(REF, ParkReason.ESCALATION, TransitionStoppedRender.head(TransitionStoppedRenderSpec.STOPPED, ReportPlane.COMMENT) + '\n' +
                TransitionStoppedRender.signals(TransitionStoppedRenderSpec.STOPPED, TransitionStoppedRenderSpec.LAW) +
                '\n\n' + EscalationParkComment.REPLY_REQUIRED_RETURN_PATH)

        and:
        (result as TakeResult.AwaitingHuman).reason() == ParkReason.ESCALATION
    }

    // FR8, D9 of add-decision-arbiter (task 6.3): the park a human is asked to act on lists every
    // decision the task carries, numbered and attributed, after the question — from the outcome's
    // final context (D15), so a decision made in this run is listed too.
    // Scenario: pipeline/decision-arbiter / An escalation park lists the task's decisions
    def "the escalation park comment lists the task's two decisions with numbers and authors after the question"() {
        given:
        tracker.fetchTask(REF) >> TrackerTaskFixtures.taskWith(REF, new TrackerTaskState.Working(INSTANCE.value()))
        def question = new EscalationReport.DecisionNeeded(UntrustedText.agent('Which approach?'), ConsultOptions.ofGnome([
            UntrustedText.agent('A'),
            UntrustedText.agent('B')
        ]))
        def context = new TaskContext('PROJ-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), [
            new Decision('use postgres', 'plan', 'claude@built-in', AT, DecisionScope.TASK),
            new Decision('keep the schema', 'build', 'tracker', AT, DecisionScope.TASK)
        ])
        String posted = null

        when:
        TakeEscalationExit.exit(new TaskOutcome.Escalated(STATE, context, question),
                TrackerTaskFixtures.orderFor(REF, tracker, INSTANCE), VirtualTimeRetries.terminalWrite())

        then:
        1 * tracker.park(REF, ParkReason.ESCALATION, _) >> { _, __, String text ->
            posted = text
        }

        and: 'both decisions, each with its number and author, after the question'
        def lines = posted.readLines()
        // the author leaves through the comment plane's field exit, which breaks the mention
        def arbiter = ReportPlane.COMMENT.field(UntrustedText.branchDocument('claude@built-in'))
        def first = lines.indexOf("  - #1 (by ${arbiter}) [stage: plan]".toString())
        def second = lines.indexOf('  - #2 (by tracker) [stage: build]')
        def asked = lines.findIndexOf { it.contains('Which approach?') }
        asked >= 0 && first> asked && second> first
        posted.contains('use postgres') && posted.contains('keep the schema')

        and: 'the return path still closes the comment'
        posted.endsWith(EscalationParkComment.REPLY_REQUIRED_RETURN_PATH)
    }

    // FR13, D12, UX3: infra-kind escalations need a fix, not a reply — distinct return-path wording.
    def "exit parks #kind escalation as INFRA with a fix-and-return report, no reply wording"() {
        given:
        tracker.fetchTask(REF) >> TrackerTaskFixtures.taskWith(REF, new TrackerTaskState.Working(INSTANCE.value()))

        when:
        def result = TakeEscalationExit.exit(new TaskOutcome.Escalated(STATE, FinalContextFixture.ANY, escalationReport), TrackerTaskFixtures.orderFor(REF, tracker, INSTANCE), VirtualTimeRetries.terminalWrite())

        then:
        1 * tracker.park(REF, ParkReason.INFRA, { String r ->
            !r.toLowerCase().contains('reply') &&
            r.endsWith(EscalationParkComment.INFRA_RETURN_PATH)
        })

        and:
        (result as TakeResult.AwaitingHuman).reason() == ParkReason.INFRA

        where:
        kind | escalationReport
        'CannotVerify' | new EscalationReport.CannotVerify(new CheckRef(0, UntrustedText.manifest('command:test')), UntrustedText.subprocess('timed out'), UntrustedText.subprocess(''))
        'CannotExecute' | new EscalationReport.CannotExecute(UntrustedText.subprocess('executor crashed'), [])
        'PipelineMismatch' | new EscalationReport.PipelineMismatch(new MismatchCause.StaleStage(UntrustedText.branchDocument('old-stage')))
        'PipelineMismatch of a gone rule' | new EscalationReport.PipelineMismatch(new MismatchCause.RuleGone(new RuleRef('build', new Signal('needs-revision'))))
    }

    // FR7 of add-claim-heartbeat: the park write is git-unfenced, so a claim reaped/taken over
    // mid-run must NOT overwrite the new holder's state — the pre-write guard skips the park.
    def "exit skips the park when the claim is no longer ours (#state)"() {
        given: 'the pre-write check sees the claim is not held by this instance'
        tracker.fetchTask(REF) >> TrackerTaskFixtures.taskWith(REF, state)
        def escalated = new TaskOutcome.Escalated(STATE, FinalContextFixture.ANY, new EscalationReport.AttemptsExhausted(3))

        when:
        def result = TakeEscalationExit.exit(escalated, TrackerTaskFixtures.orderFor(REF, tracker, INSTANCE), VirtualTimeRetries.terminalWrite())

        then: 'no park is written'
        0 * tracker.park(*_)

        and: 'the run still returns the mapped AwaitingHuman result (the branch carries the outcome)'
        result instanceof TakeResult.AwaitingHuman
        (result as TakeResult.AwaitingHuman).reason() == ParkReason.ESCALATION

        where:
        state << [
            new TrackerTaskState.Working('other-instance-xyz'),
            new TrackerTaskState.Ready(),
            new TrackerTaskState.Gone(),
        ]
    }
}
