package com.github.oinsio.gnomish.app.take

import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.domain.engine.EngineEvent
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TokenUsage
import com.github.oinsio.gnomish.domain.engine.UsageCost
import com.github.oinsio.gnomish.domain.engine.UsageFold
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.Snapshots
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.status.PickupHolder
import com.github.oinsio.gnomish.status.TaskSummary
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import spock.lang.Specification

/**
 * {@link TaskSummaryAssembler} maps a terminal {@link TakeResult} onto the four summary families
 * and their park reasons, and takes every fact from {@link TaskSummary#of} (design D4, D10 of
 * fix-untruthful-operator-reports). A result carries no pickup baseline and no escalation report,
 * so both are read from the pickup holder (D3, D7) by the task's id, without consuming them.
 *
 * <p>FR3 of harden-logging-observability; FR14 of add-subscription-limit-gate; FR4, FR5, FR8 of
 * fix-untruthful-operator-reports.
 */
class TaskSummaryAssemblerSpec extends Specification {

    private static final String TASK_ID = 'PROJ-1'

    private final PickupHolder pickups = new PickupHolder()
    private final TaskSummaryAssembler assembler = new TaskSummaryAssembler(pickups)

    private static final TaskState STATE = StartStates.inFirstVisit(new Position.AtStage('implement'), 2, [],
    Snapshots.executed(['sonnet': new TokenUsage(11, 22, 33, 44)]), ExecutorVersions.none())

    // FR3, FR4: each result with a final state maps to its family; the facts are the factory's
    def "#result.class.simpleName maps to #outcome"() {
        when:
        def summary = assembler.assemble(TASK_ID, result, Duration.ofSeconds(7))

        then:
        summary.outcome() == outcome
        summary.parkReason() == parkReason
        summary.stage() == 'implement'
        summary.stageAttempts() == 2
        summary.wall() == Duration.ofSeconds(7)
        summary.taskUsage() == STATE.totals()

        and: 'the holder has no entry for the task: the pickup reads as one with no engine run'
        summary.pickupUsage().rounds() == 0
        UsageFold.byModel(summary.pickupUsage()) == [:]
        summary.escalationKind() == null

        where:
        result | outcome | parkReason
        new TakeResult.Delivered(STATE, 'done') | TaskSummary.Outcome.DELIVERED | null
        new TakeResult.AwaitingHuman(STATE, ParkReason.ESCALATION, 'r') | TaskSummary.Outcome.AWAITING_HUMAN | 'ESCALATION'
        new TakeResult.AwaitingHuman(STATE, ParkReason.CHECKPOINT, 'r') | TaskSummary.Outcome.AWAITING_HUMAN | 'CHECKPOINT'
        new TakeResult.Aborted(STATE, UntrustedText.subprocess('push failed')) | TaskSummary.Outcome.ABORTED | null
        new TakeResult.Revoked(STATE, UntrustedText.tracker('claim lost')) | TaskSummary.Outcome.REVOKED | null
    }

    // FR3; FR14 of add-subscription-limit-gate: a result with no engine run has nothing to summarize
    def "#result.class.simpleName has no summary"() {
        expect:
        assembler.assemble(TASK_ID, result, Duration.ZERO) == null

        where:
        result << [
            new TakeResult.EmptyQueue(),
            new TakeResult.Skipped(UntrustedText.tracker('lost claim race')),
            new TakeResult.InfrastructureUnavailable(UntrustedText.factory('tracker down')),
            new TakeResult.OperatorPreconditionUnmet(UntrustedText.factory('re-clone on reftable'),
            DaemonConditionKind.CLONE_REF_FORMAT),
            ProviderHeldSample.held()
        ]
    }

    // FR5, D2, D3 of fix-untruthful-operator-reports: the pickup's usage is what the final totals
    //     hold beyond the totals its first engine run started from, which the holder kept for this
    //     task's id; another task's entry is not this one's.
    def "the pickup's baseline is read from the holder by the task's id"() {
        given: 'the task had spent one round before this pickup; another task started from nothing'
        def before = new UsageSnapshot([:], UsageCost.NONE, 1, null)
        def after = new UsageSnapshot([:], UsageCost.NONE, 3, null)
        def finalState = StartStates.inFirstVisit(new Position.AtStage('implement'), 2, [], after, ExecutorVersions.none())
        pickups.pickupStarted(TASK_ID)
        pickups.onEvent(new EngineEvent.RunStarted(TASK_ID, new Position.AtStage('implement'), 1, before))
        pickups.onEvent(new EngineEvent.RunStarted('PROJ-2', new Position.AtStage('implement'), 0, UsageSnapshot.EMPTY))

        when: 'the log line and the ledger line of one result are assembled separately'
        def first = assembler.assemble(TASK_ID, new TakeResult.Delivered(finalState, 'done'), Duration.ZERO)
        def second = assembler.assemble(TASK_ID, new TakeResult.Delivered(finalState, 'done'), Duration.ZERO)

        then: 'each reports the two rounds of this pickup, and the task the three of the task'
        first.pickupUsage().rounds() == 2
        first.taskUsage().rounds() == 3
        second.pickupUsage().rounds() == 2
    }

    // FR8, D7 of fix-untruthful-operator-reports: an escalation park names the kind the engine's
    //     own outcome carried, which only the holder saw; the result carries the park reason only.
    def "an escalation park takes its kind from the holder"() {
        given:
        pickups.pickupStarted(TASK_ID)
        pickups.onEvent(new EngineEvent.TaskFinished(TASK_ID,
                new TaskOutcome.Escalated(STATE, FinalContextFixture.ANY, new EscalationReport.AttemptsExhausted(3))))

        when:
        def summary = assembler.assemble(TASK_ID, new TakeResult.AwaitingHuman(STATE, ParkReason.ESCALATION, 'r'), Duration.ZERO)

        then:
        summary.escalationKind() == 'attemptsExhausted'
        summary.parkReason() == 'ESCALATION'
    }

    /** The totals of a task that has recorded {@code rounds} rounds. */
    private static UsageSnapshot rounds(int rounds) {
        new UsageSnapshot([:], UsageCost.NONE, rounds, null)
    }

    // FR16, D14 of fix-untruthful-operator-reports: the crash arm's result carries the state the
    //     branch records, so the pickup keeps the rounds it recorded before the crash
    // Scenario: observability/factory-logging / A crashed pickup keeps the rounds it recorded
    def "FR16: a crashed pickup's summary names the stage the branch records and the rounds it recorded"() {
        given: 'a task with one recorded round, whose pickup recorded two more before its run died'
        pickups.pickupStarted(TASK_ID)
        pickups.onEvent(new EngineEvent.RunStarted(TASK_ID, new Position.AtStage('implement'), 1, rounds(1)))
        def recorded = StartStates.inFirstVisit(new Position.AtStage('review'), 2, [], rounds(3), ExecutorVersions.none())

        when: 'the abort protocol ends the crash with the recorded state'
        def summary = assembler.assemble(TASK_ID,
                new TakeResult.Aborted(recorded, UntrustedText.subprocess('uncaught exception')), Duration.ofSeconds(5))

        then:
        summary.outcome() == TaskSummary.Outcome.ABORTED
        summary.stage() == 'review'
        summary.stageAttempts() == 2
        summary.pickupUsage().rounds() == 2
        summary.taskUsage().rounds() == 3
    }

    // FR16, D14 of fix-untruthful-operator-reports: a quarantine before any engine run reports the
    //     task's recorded figures and none for the pickup
    // Scenario: observability/factory-logging / A quarantined task keeps its recorded figures
    def "FR16: a quarantined task's summary names zero rounds for the pickup and the recorded rounds for the task"() {
        given: 'a pickup that started no engine run, of a task with three recorded rounds'
        pickups.pickupStarted(TASK_ID)
        def executed = STATE.totals()
        def threeRounds = new UsageSnapshot(executed.byRole(), executed.cost(), 3, executed.through())
        def recorded = StartStates.inFirstVisit(new Position.AtStage('implement'), 1, [], threeRounds, ExecutorVersions.none())

        when:
        def summary = assembler.assemble(TASK_ID,
                new TakeResult.AwaitingHuman(recorded, ParkReason.INFRA, 'quarantined'), Duration.ofSeconds(1))

        then:
        summary.parkReason() == 'INFRA'
        summary.pickupUsage().rounds() == 0
        UsageFold.byModel(summary.pickupUsage()) == [:]
        summary.taskUsage().rounds() == 3
        UsageFold.byModel(summary.taskUsage()) == ['sonnet': new TokenUsage(11, 22, 33, 44)]
    }

    // FR16, D14 of fix-untruthful-operator-reports: a failure arm's result with no state claims the
    //     outcome, the park reason and the wall time only, even with a baseline in the holder — no
    //     call of since that the missing totals would refuse
    def "FR16: a #variant with no state summarizes the outcome and the wall time only"() {
        given: 'a pickup whose engine run had started from one recorded round'
        pickups.pickupStarted(TASK_ID)
        pickups.onEvent(new EngineEvent.RunStarted(TASK_ID, new Position.AtStage('implement'), 1, rounds(1)))

        when:
        def summary = assembler.assemble(TASK_ID, result, Duration.ofSeconds(4))

        then:
        summary.outcome() == outcome
        summary.parkReason() == parkReason
        summary.stage() == null
        summary.stageAttempts() == 0
        summary.wall() == Duration.ofSeconds(4)
        summary.pickupUsage() == UsageSnapshot.EMPTY
        summary.taskUsage() == UsageSnapshot.EMPTY

        where:
        variant | result | outcome | parkReason
        'crash' | new TakeResult.Aborted(null, UntrustedText.subprocess('boom')) | TaskSummary.Outcome.ABORTED | null
        'quarantine' | new TakeResult.AwaitingHuman(null, ParkReason.INFRA, 'quarantined') | TaskSummary.Outcome.AWAITING_HUMAN | 'INFRA'
    }
}
