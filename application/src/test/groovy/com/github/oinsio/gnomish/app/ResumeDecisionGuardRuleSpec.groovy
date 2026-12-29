package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.MismatchCause
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.RunChange
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskRun
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.Replies
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR9 of model-task-run-aggregate (design D12, row "{@code TaskRun.handle}", its exemption):
 * {@link ResumeDecisionGuard} tests the recorded outcome itself, before any write, to word the
 * refusal of a {@code --decision} for the operator per outcome. The rule it words is the task
 * run's: a return with a reply is refused where {@code TaskRun.handle(ReturnWithReply)} refuses
 * it. This spec asserts, over every pair of recorded outcome and position a branch can carry, that
 * the guard refuses exactly where the run refuses, so the wording cannot drift from the rule
 * unseen. No pair is set aside: the run admits a reply at a gate whatever the outcome says (row 21 of
 * add-signal-transitions), as the guard does. The one refusal the guard leaves to the run is a
 * mistyped signal line at a gate (row 23), which is judged by the line and not by the pair.
 */
class ResumeDecisionGuardRuleSpec extends Specification {

    private static final TaskContext CONTEXT =
    new TaskContext('manual-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), [])
    private static final Decision DECISION = new Decision('use postgres', 'build', 'human', null, DecisionScope.TASK)

    private static final Position STAGE = new Position.AtStage('build')
    private static final Position GATE = new Position.AwaitingApproval('build')
    private static final Position END = new Position.PipelineEnd()

    private static final List<EscalationReport> KINDS = [
        new EscalationReport.AttemptsExhausted(3),
        new EscalationReport.DecisionNeeded(UntrustedText.agent('which database?'), ConsultOptions.ofGnome([
            UntrustedText.agent('postgres')
        ])),
        new EscalationReport.CannotVerify(
        new CheckRef(0, UntrustedText.manifest('command:./gradlew test')),
        UntrustedText.subprocess('timeout'), UntrustedText.subprocess('trace')),
        new EscalationReport.CannotExecute(UntrustedText.subprocess('agent crashed'), []),
        new EscalationReport.PipelineMismatch(new MismatchCause.StaleStage(UntrustedText.branchDocument('stale'))),
        new EscalationReport.BudgetExhausted(UntrustedText.agent('token bound 1000')),
        new EscalationReport.TransitionStopped(
        new RuleRef('build', new Signal('again')), EscalationReport.TransitionStopped.Reason.TASK_LIMIT, 15, []),
    ]

    def "the kinds hold one report per permitted subclass"() {
        expect:
        KINDS*.getClass() as Set == EscalationReport.permittedSubclasses as Set
    }

    // FR9, D12: the guard words the run's refusal, and refuses nothing else
    def "the guard refuses a --decision over #shape exactly where the task run refuses the reply"() {
        expect:
        guardRefuses(outcome, position) == runRefuses(outcome, position)

        where:
        [shape, outcome, position] << pairs()
    }

    private static List<List<Object>> pairs() {
        def pairs = []
        gateOutcomes().each {
            pairs << [
                'a gate with ' + (it == null ? 'no outcome'
                : it instanceof RecordedOutcome.Escalated ? 'an escalation, ' + it.report().getClass().simpleName
                : it.getClass().simpleName),
                it,
                GATE
            ]
        }
        pairs << [
            'an interrupted run',
            null,
            STAGE
        ]
        KINDS.each {
            pairs << [
                'an escalation, ' + it.getClass().simpleName,
                new RecordedOutcome.Escalated(it),
                STAGE
            ]
        }
        pairs << [
            'an abort',
            new RecordedOutcome.Aborted('build', UntrustedText.factory('aborted')),
            STAGE
        ]
        pairs << [
            'a legacy pause past its stage',
            new RecordedOutcome.Paused('build'),
            STAGE
        ]
        pairs << [
            'a completion',
            new RecordedOutcome.Completed(),
            END
        ]
        pairs
    }

    private static List<RecordedOutcome> gateOutcomes() {
        def outcomes = [
            null,
            new RecordedOutcome.Paused('build'),
            new RecordedOutcome.Aborted('build', UntrustedText.factory('aborted')),
            new RecordedOutcome.Completed(),
        ]
        KINDS.each {
            outcomes << new RecordedOutcome.Escalated(it)
        }
        outcomes
    }

    private static boolean guardRefuses(RecordedOutcome outcome, Position position) {
        try {
            ResumeDecisionGuard.requireReplyAdmitted('manual-1', outcome, position, DECISION.body())
            false
        } catch (UsageException ignored) {
            true
        }
    }

    private static boolean runRefuses(RecordedOutcome outcome, Position position) {
        def state = StartStates.inFirstVisit(position, 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none())
        def run = new TaskRun(CONTEXT, state, outcome, null, false)
        run.handle(Replies.returned(DECISION, RuleFreeLaw.DEFINITION)) instanceof RunChange.Refused
    }
}
