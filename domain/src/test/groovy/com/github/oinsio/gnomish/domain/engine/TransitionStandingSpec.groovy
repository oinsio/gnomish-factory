package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.TransitionStanding.Gate
import com.github.oinsio.gnomish.domain.engine.TransitionStanding.Limit
import com.github.oinsio.gnomish.domain.engine.TransitionStanding.RuleCount
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.TransitionLimits
import spock.lang.Specification

/**
 * {@link TransitionStanding}, what a task's recorded counts and pending signal stand at against a
 * law, and {@link Advancement#afterApproval}, the one answer to where an approval leads (design
 * D16, D21 of add-signal-transitions). Both are asked over the law of {@code
 * AdvancementSignalSpec}, whose gate {@code review-plan} gives {@code plan-invalid} to the side
 * stage {@code revise-plan}, for a human and, since a signal that waits at a gate is a round's own,
 * for the stage.
 *
 * <p>Implements FR16 of add-signal-transitions (task 4.3).
 */
class TransitionStandingSpec extends Specification {

    static final PipelineDefinition LAW = AdvancementSignalSpec.LAW_WITH_PENDING
    static final RuleRef REVISION = AdvancementSignalSpec.REVIEW_REVISION
    static final RuleRef REPLAN = AdvancementSignalSpec.REVIEW_REPLAN
    static final RuleRef GATE_RULE = AdvancementSignalSpec.GATE_PLAN_INVALID
    static final Position GATE = new Position.AwaitingApproval('review-plan')
    static final PendingSignal FOLLOWED = new PendingSignal(GATE_RULE.signal(), SignalSource.STAGE, [])
    static final PendingSignal DROPPED = new PendingSignal(new Signal('dropped'), SignalSource.STAGE, [])

    static TaskState state(Position position, TransitionCounts counts, PendingSignal pending = null) {
        new TaskState(position, new StageVisit(9, VisitOpening.ADVANCED), 0, [], UsageSnapshot.EMPTY,
        ExecutorVersions.none(), [], 0, counts, Optional.ofNullable(pending), Optional.empty())
    }

    static PipelineDefinition lawWithLimits(int ruleLimit, int taskLimit) {
        new PipelineDefinition('1', AdvancementSignalSpec.LIMITS, LAW.stages(), null, [], [], LAW.sideStages(),
        new TransitionLimits(ruleLimit, taskLimit))
    }

    // --- TransitionStanding.of ---

    // FR16: a rule within its limit
    def "each counted rule stands against its own limit or the configured one, the task against the task limit"() {
        given: 'two transitions under the configured limit, one under a rule with its own limit 2, seven in the life'
        def counts = TransitionCountsSpec.taken([(REVISION): 2, (REPLAN): 1], 7)

        expect:
        TransitionStanding.of(state(new Position.AtStage('review'), counts), lawWithLimits(4, 9)) ==
                new TransitionStanding([
                    new RuleCount(REVISION, 2, new Limit.Known(4)),
                    new RuleCount(REPLAN, 1, new Limit.Known(2))
                ], 3, 9, 7, Optional.empty())
    }

    // FR16: a counted rule of a side stage is found as one of the main line is
    def "a counted rule of a side stage stands against its limit"() {
        given:
        def counts = TransitionCountsSpec.taken([(AdvancementSignalSpec.SIDE_AGAIN): 1], 1)

        expect:
        TransitionStanding.of(state(new Position.AtStage('plan'), counts), LAW).rules() ==
                [
                    new RuleCount(AdvancementSignalSpec.SIDE_AGAIN, 1, new Limit.Known(5))
                ]
    }

    // FR16: a rule gone
    def "a counted rule the law no longer holds is gone, its count kept: #why"() {
        given:
        def counts = TransitionCountsSpec.taken([(rule): 1, (REVISION): 1], 2)

        expect:
        TransitionStanding.of(state(new Position.AtStage('review'), counts), LAW) ==
                new TransitionStanding([
                    new RuleCount(rule, 1, new Limit.RuleGone()),
                    new RuleCount(REVISION, 1, new Limit.Known(5))
                ], 2, 15, 2, Optional.empty())

        where:
        why | rule
        'its stage left the law' | new RuleRef('gone', REVISION.signal())
        'its stage gives the signal no more' | new RuleRef('review', new Signal('dropped'))
    }

    // FR16: after a human act the lifetime total is all that is left to show
    def "a task with no transition since the last human act counts no rule and keeps the lifetime total"() {
        expect:
        TransitionStanding.of(state(new Position.AtStage('plan'), TransitionCountsSpec.taken([:], 6)), LAW) ==
        new TransitionStanding([], 0, 15, 6, Optional.empty())
    }

    // FR16: a gate with a rule, a gate whose rule is gone
    def "a gate with a pending signal shows it and where the approval leads: #why"() {
        expect:
        TransitionStanding.of(state(GATE, TransitionCounts.none(), pending), LAW).gate() ==
                Optional.of(new Gate(pending, approval))

        where:
        why | pending | approval
        'the rule holds' | FOLLOWED | new ApprovalTarget.Leads(new Position.AtStage('revise-plan'))
        'the rule is gone' | DROPPED | new ApprovalTarget.RuleGone(new RuleRef('review-plan', DROPPED.signal()))
    }

    // FR16: a gate with no signal
    def "no gate is shown #why"() {
        expect:
        TransitionStanding.of(state(position, TransitionCounts.none(), pending), LAW).gate().isEmpty()

        where:
        why | position | pending
        'at a gate with no pending signal' | GATE | null
        'at a stage' | new Position.AtStage('review') | null
        'at a stage whose state still names a signal' | new Position.AtStage('review-plan') | FOLLOWED
    }

    def "the counted rules are a copy the caller cannot change"() {
        given:
        def rules = [
            new RuleCount(REVISION, 1, new Limit.Known(5))
        ]
        def standing = new TransitionStanding(rules, 1, 15, 1, Optional.empty())

        when:
        rules.clear()

        then:
        standing.rules().size() == 1
    }

    // --- Advancement.afterApproval ---

    // FR16, row 21: an approval with no pending signal takes the gate's exit
    def "afterApproval of #gate with no pending signal is the stage's exit"() {
        expect:
        Advancement.afterApproval(LAW, gate, Optional.empty()) == new ApprovalTarget.Leads(exit)

        where:
        gate | exit
        'review-plan' | new Position.AtStage('implement')
        'sign-off' | new Position.PipelineEnd()
    }

    // FR16, row 21: the approval follows the pending signal's rule, else says it is gone
    def "afterApproval with a pending signal: #why"() {
        expect:
        Advancement.afterApproval(law, gate, Optional.of(new PendingSignal(signal, SignalSource.STAGE, []))) == target

        where:
        why | law | gate | signal || target
        'the rule leads to its target' | LAW | 'review-plan' | GATE_RULE.signal() || new ApprovalTarget.Leads(new Position.AtStage('revise-plan'))
        'the stage has no such rule' | LAW | 'review-plan' | DROPPED.signal() || new ApprovalTarget.RuleGone(new RuleRef('review-plan', DROPPED.signal()))
        'the rule allows the source no more' | AdvancementSignalSpec.LAW | 'review-plan' | GATE_RULE.signal() || new ApprovalTarget.RuleGone(GATE_RULE)
        'the gate left the law with its rules' | LAW | 'gone' | GATE_RULE.signal() || new ApprovalTarget.RuleGone(new RuleRef('gone', GATE_RULE.signal()))
    }

    // Row 21, D6: an approval resets the working counts, so no limit stops the signal it follows
    def "a spent limit does not change where an approval leads"() {
        given:
        def spent = TransitionCountsSpec.taken([(GATE_RULE): 5], 5)

        expect:
        TransitionStanding.of(state(GATE, spent, FOLLOWED), lawWithLimits(5, 5)).gate().get().approval() ==
                new ApprovalTarget.Leads(new Position.AtStage('revise-plan'))
    }

    def "afterApproval refuses a gate the law does not declare when no signal is pending"() {
        when:
        Advancement.afterApproval(LAW, 'gone', Optional.empty())

        then:
        def e = thrown(IllegalStateException)
        e.message == "the pipeline declares no stage named 'gone', so its gate has no exit"
    }
}
