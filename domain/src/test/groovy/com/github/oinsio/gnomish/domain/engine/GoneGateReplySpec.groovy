package com.github.oinsio.gnomish.domain.engine

import static com.github.oinsio.gnomish.domain.engine.AdvancementSignalSpec.GATE_PLAN_INVALID
import static com.github.oinsio.gnomish.domain.engine.AdvancementSignalSpec.LAW
import static com.github.oinsio.gnomish.domain.engine.AdvancementSignalSpec.PLAN_INVALID

import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * A human's act at a gate the law cannot open any more (FR11, FR15, design D25 of
 * add-signal-transitions): the rule of the pending signal is gone, or the gate's stage is. {@link
 * TaskRun#handle} follows the reply's own signal first, refuses a mistyped line, and answers everything
 * else as the mismatch, with nothing changed. The law is {@link AdvancementSignalSpec#LAW}, whose gate
 * {@code review-plan} takes {@code plan-invalid} from a human and nothing from a stage.
 *
 * <p>Implements FR11, FR15 of add-signal-transitions (task 7.5a).
 */
class GoneGateReplySpec extends Specification {

    private static final Instant AT = Instant.parse('2026-12-28T10:00:00Z')
    private static final Signal NEEDS_WORK = new Signal('needs-work')
    private static final TaskContext CONTEXT =
    new TaskContext('TASK-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), [])
    private static final String SEND_BACK = 'Signal: plan-invalid\nThe plan misses the index.'

    /** The law with the gate's stage taken out of the main line. */
    private static final PipelineDefinition WITHOUT_STAGE = new PipelineDefinition('1', AdvancementSignalSpec.LIMITS,
    LAW.stages().findAll {
        it.name() != 'review-plan'
    }, null, [], [], LAW.sideStages())

    private static final EscalationReport.PipelineMismatch RULE_GONE = ruleGone(NEEDS_WORK)
    private static final EscalationReport.PipelineMismatch STAGE_GONE =
    new EscalationReport.PipelineMismatch(new MismatchCause.StaleStage(UntrustedText.branchDocument('review-plan')))

    private static EscalationReport.PipelineMismatch ruleGone(Signal signal) {
        new EscalationReport.PipelineMismatch(new MismatchCause.RuleGone(new RuleRef('review-plan', signal)))
    }

    private static TaskRun gated(Signal pending, RecordedOutcome outcome = new RecordedOutcome.Paused('review-plan')) {
        def state = new TaskState(new Position.AwaitingApproval('review-plan'), new StageVisit(4, VisitOpening.ADVANCED), 0, [],
        UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0, TransitionCounts.none(),
        Optional.ofNullable(pending).map {
            new PendingSignal(it, SignalSource.STAGE, [])
        }, Optional.empty())
        new TaskRun(CONTEXT, state, outcome, null, false)
    }

    private static RunChange returned(TaskRun run, String reply, PipelineDefinition law = LAW) {
        def answer = DecisionBuilder.answering(law, run.state().position(), null, [], reply, HumanAuthor.TRACKER, AT)
        run.handle(new RunCommand.ReturnWithReply(answer, law))
    }

    // Scenario: pipeline/stage-transitions / A reply's signal replaces a pending signal whose rule is gone
    def "row 22: a reply's signal is followed though the pending signal's rule is gone, over #outcome"() {
        when:
        def run = (returned(gated(NEEDS_WORK, outcome), SEND_BACK) as RunChange.Applied).run()

        then:
        run.context().decisions()*.body() == [SEND_BACK]
        run.outcome() == null
        run.state().position() == new Position.AtStage('revise-plan')
        run.state().visit() == new StageVisit(5, VisitOpening.SIGNALLED, Optional.of(new EntryReason(GATE_PLAN_INVALID, SignalSource.HUMAN)), OptionalInt.of(1))
        run.state().pendingSignal().isEmpty()

        where:
        outcome << [
            new RecordedOutcome.Paused('review-plan'),
            new RecordedOutcome.Escalated(RULE_GONE),
            null
        ]
    }

    // Scenario: pipeline/stage-transitions / A reply with no signal does not open a gate whose pending rule is gone
    def "a reply with no signal line answers the mismatch: '#reply'"() {
        expect:
        returned(gated(NEEDS_WORK), reply) == new RunChange.Mismatched(RULE_GONE)

        where:
        reply << [
            'Looks good, go on.',
            'Supersedes: #7\ngo on'
        ]
    }

    def "a rule that takes the pending signal from a human alone is gone for the stage that gave it, and the human may still give it"() {
        expect:
        returned(gated(PLAN_INVALID), 'Looks good.') == new RunChange.Mismatched(ruleGone(PLAN_INVALID))
        returned(gated(PLAN_INVALID), SEND_BACK) instanceof RunChange.Applied
    }

    // Row 23 holds: the human meant a signal, and learns that the line gives none
    def "row 23: a mistyped signal line is refused though the pending signal's rule is gone: '#line'"() {
        expect:
        returned(gated(NEEDS_WORK), line) == new RunChange.Refused(RunRefusal.REPLY_AT_GATE)

        where:
        line << [
            'Signal:plan-invalid',
            'Signal: needs-work'
        ]
    }

    def "a gate whose stage left the pipeline answers the mismatch whatever the reply says: '#reply', pending #pending"() {
        expect:
        returned(gated(pending), reply, WITHOUT_STAGE) == new RunChange.Mismatched(mismatch)

        where:
        [reply, pending, mismatch] << [
            [
                'Looks good.',
                SEND_BACK,
                'Signal:plan-invalid'
            ],
            [
                [null, STAGE_GONE],
                [NEEDS_WORK, RULE_GONE]
            ]
        ].combinations().collect { r, row -> [r, *row] }
    }

    // Scenario: pipeline/stage-transitions / A pending signal with no rule parks at approval
    def "an approval with no reply answers the mismatch: #what"() {
        expect:
        gated(pending).handle(new RunCommand.Approve(new Position.AwaitingApproval('review-plan'), law)) == new RunChange.Mismatched(mismatch)

        where:
        what | pending | law || mismatch
        'the rule is gone' | NEEDS_WORK | LAW || RULE_GONE
        'the stage is gone' | null | WITHOUT_STAGE || STAGE_GONE
    }

    def "an approval of another gate than the run's is refused before the law is asked"() {
        expect:
        gated(NEEDS_WORK).handle(new RunCommand.Approve(new Position.AwaitingApproval('sign-off'), LAW)) == new RunChange.Refused(RunRefusal.NOT_AT_GATE)
    }

    // D25: a return of either park of a gate answers it, so take reads a reply after both
    def "the run records the park of its gate: #parked with #outcome"() {
        expect:
        gated(null, outcome).parkedAtGate() == parked

        where:
        outcome || parked
        new RecordedOutcome.Paused('review-plan') || true
        new RecordedOutcome.Escalated(RULE_GONE) || true
        new RecordedOutcome.Escalated(STAGE_GONE) || true
        new RecordedOutcome.Paused('plan') || false
        new RecordedOutcome.Escalated(new EscalationReport.AttemptsExhausted(3)) || false
        new RecordedOutcome.Aborted('plan#0', UntrustedText.subprocess('died')) || false
        null || false
    }

    def "a run at a stage records no park of a gate, whatever its outcome"() {
        expect:
        !new TaskRun(CONTEXT, AdvancementSignalSpec.at(new Position.AtStage('review-plan')), outcome, null, false).parkedAtGate()

        where:
        outcome << [
            new RecordedOutcome.Paused('review-plan'),
            new RecordedOutcome.Escalated(RULE_GONE)
        ]
    }
}
