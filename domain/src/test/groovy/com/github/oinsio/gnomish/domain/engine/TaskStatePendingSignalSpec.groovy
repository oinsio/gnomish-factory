package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.PassPipelines
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import java.time.Instant
import spock.lang.Specification

/**
 * The pending signal of {@link TaskState} (design D12 of add-signal-transitions; FR11): absent by
 * default, carried by every transition but the approval, whose state holds none. Recording one at a
 * gate and following it on approval are task 7.4's; this pins the field the wire carries.
 *
 * <p>Implements FR11 of add-signal-transitions (task 4.1).
 */
class TaskStatePendingSignalSpec extends Specification {

    static final PendingSignal PENDING = new PendingSignal(new Signal('needs-revision'), SignalSource.STAGE)
    static final def PIPELINE = PassPipelines.gated('review', 'implement')

    static AttemptRecord round(AttemptRecord.Result result) {
        AttemptRecords.of(0, result, Instant.EPOCH, [], ExecutorUsage.none(), [], Stop.none())
    }

    static TaskState gateHolding(Optional<PendingSignal> pending) {
        new TaskState(new Position.AwaitingApproval('review'), new StageVisit(4, VisitOpening.ADVANCED), 0,
                [
                    round(AttemptRecord.Result.PASSED).inVisit(4)
                ], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0,
                TransitionCounts.none(), pending)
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
    def "the approval of the gate removes the pending signal"() {
        when:
        def approved = gateHolding(Optional.of(PENDING)).approved(PIPELINE)

        then:
        approved.pendingSignal().isEmpty()
        approved.visit().opening() == VisitOpening.APPROVED
        approved.position() == new Position.PipelineEnd()
    }

    def "two states that differ only in their pending signal are not equal"() {
        expect:
        gateHolding(Optional.of(PENDING)) != gateHolding(Optional.empty())
        gateHolding(Optional.of(PENDING)) == gateHolding(Optional.of(new PendingSignal(new Signal('needs-revision'), SignalSource.STAGE)))
    }
}
