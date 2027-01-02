package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.PassPipelines
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.TransitionLimits
import java.time.Instant
import spock.lang.Specification

/**
 * The pending signal of {@link TaskState} (design D12 of add-signal-transitions; FR11): absent by
 * default, recorded by the pass of a manual stage ({@code AdvancementSignalSpec}, row 15), carried by
 * every transition but the approval, which follows it and whose state holds none (row 21).
 *
 * <p>Implements FR11 of add-signal-transitions (tasks 4.1, 7.4).
 */
class TaskStatePendingSignalSpec extends Specification {

    static final PendingSignal PENDING = new PendingSignal(new Signal('needs-revision'), SignalSource.STAGE, [])
    static final def PIPELINE = PassPipelines.gated('review', 'implement')

    /** {@link #PIPELINE} whose gate {@code review} has a rule for the pending signal. */
    static final PipelineDefinition RULED = SignalledPassSpecBase.law([
        SignalledPassSpecBase.stage('implement'),
        SignalledPassSpecBase.stage('review', ['needs-revision': 'implement'], AdvancementMode.MANUAL)
    ])

    static AttemptRecord round(AttemptRecord.Result result) {
        AttemptRecords.of(0, result, Instant.EPOCH, [], ExecutorUsage.none(), [], Stop.none())
    }

    static TaskState gateHolding(Optional<PendingSignal> pending, TransitionCounts counts = TransitionCounts.none()) {
        new TaskState(new Position.AwaitingApproval('review'), new StageVisit(4, VisitOpening.ADVANCED), 0,
                [
                    round(AttemptRecord.Result.PASSED).inVisit(4)
                ], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0,
                counts, pending, Optional.empty())
    }

    def "a state holds no pending signal unless one is recorded"() {
        expect:
        TaskState.atStart(PIPELINE).pendingSignal().isEmpty()
        new TaskState(new Position.AtStage('implement'), StageVisit.first(), 0, [], UsageSnapshot.EMPTY,
        ExecutorVersions.none(), [], 0, TransitionCounts.none()).pendingSignal().isEmpty()
        gateHolding(Optional.of(PENDING)).pendingSignal() == Optional.of(PENDING)
    }

    // D12: no commit but the approval and a reply at the gate removes it (FR11)
    def "the transition #name carries the pending signal"() {
        expect:
        transition(gateHolding(Optional.of(PENDING))).pendingSignal() == Optional.of(PENDING)

        where:
        name | transition
        'withPendingPolls' | { TaskState it -> it.withPendingPolls([]) }
        'recordUnburnedRound' | { TaskState it ->
            it.recordUnburnedRound(round(AttemptRecord.Result.CANNOT_VERIFY), ExecutorVersions.none())
        }
        'decided' | { TaskState it -> it.decided() }
        'resumed' | { TaskState it -> it.resumed() }
        'startOfStage' | { TaskState it -> it.decided().startOfStage() }
    }

    // Scenario: git/git-task-persistence / Approval consumes the pending signal
    def "the approval of the gate removes the pending signal and follows its rule: the target, a signalled visit, and the counts raised after the reset"() {
        given: 'one transition taken since the last human act'
        def rule = new RuleRef('review', PENDING.signal())
        def reason = new EntryReason(rule, SignalSource.STAGE)
        def earlier = TransitionCounts.recorded([
            new StageVisit(2, VisitOpening.SIGNALLED, Optional.of(reason))
        ], 1)

        when:
        def approved = gateHolding(Optional.of(PENDING), earlier).approved(RULED)

        then:
        approved.pendingSignal().isEmpty()
        approved.position() == new Position.AtStage('implement')
        approved.visit() == new StageVisit(5, VisitOpening.SIGNALLED, Optional.of(reason))
        approved.transitions() == TransitionCounts.recorded([approved.visit()], 2)
    }

    // D6, D12: an approval resets the counts before it raises them, so no limit can stop what it follows
    // Scenario: pipeline/stage-transitions / Approval follows the pending signal
    def "FR11, row 21 through handle: the approval of a parked gate follows the pending signal though both limits are spent, and is one transition the stage's signal took"() {
        given: 'a law that lets a rule and a task take one transition, and a gate reached after that one'
        def tight = new PipelineDefinition(RULED.schemaVersion(), RULED.defaultLimits(), RULED.stages(), null, [], [], [], new TransitionLimits(1, 1))
        def reason = new EntryReason(new RuleRef('review', PENDING.signal()), SignalSource.STAGE)
        def spent = TransitionCounts.recorded([
            new StageVisit(2, VisitOpening.SIGNALLED, Optional.of(reason))
        ], 1)
        def gated = gateHolding(Optional.of(PENDING), spent)
        def parked = new TaskRun(TransitionCountsSpec.CONTEXT, gated, new RecordedOutcome.Paused('review'), null, false)

        when:
        def change = parked.handle(new RunCommand.Approve(new Position.AwaitingApproval('review'), tight))

        then:
        def run = (change as RunChange.Applied).run()
        run.outcome() == null
        run.context().decisions().isEmpty()
        run.state().position() == new Position.AtStage('implement')
        run.state().visit() == new StageVisit(5, VisitOpening.SIGNALLED, Optional.of(reason))
        run.state().transitions() == TransitionCounts.recorded([run.state().visit()], 2)

        and: 'the event names the stage as the source: the approval only let its signal take effect'
        TransitionEvents.taken('TASK-1', gated, run.state()) ==
                Optional.of(new EngineEvent.TransitionTaken('TASK-1', reason, 'implement', 5))
    }

    def "a gate with no pending signal is approved to the stage's exit, whatever its rules"() {
        when:
        def approved = gateHolding(Optional.empty()).approved(RULED)

        then:
        approved.position() == new Position.PipelineEnd()
        approved.visit() == new StageVisit(5, VisitOpening.APPROVED)
        approved.transitions() == TransitionCounts.none()
        TransitionEvents.taken('TASK-1', gateHolding(Optional.empty()), approved).isEmpty()
    }

    // FR15: the caller hands such a gate to the engine, which parks it; an approval that reaches here writes nothing
    def "the approval of a gate whose pending signal has no rule is refused, naming the rule"() {
        when:
        gateHolding(Optional.of(PENDING)).approved(PIPELINE)

        then:
        def refused = thrown(IllegalStateException)
        refused.message.contains('review')
        refused.message.contains('needs-revision')
    }

    def "two states that differ only in their pending signal are not equal"() {
        expect:
        gateHolding(Optional.of(PENDING)) != gateHolding(Optional.empty())
        gateHolding(Optional.of(PENDING)) == gateHolding(Optional.of(new PendingSignal(new Signal('needs-revision'), SignalSource.STAGE, [])))
    }
}
