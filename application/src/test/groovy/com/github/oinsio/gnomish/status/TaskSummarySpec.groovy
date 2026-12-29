package com.github.oinsio.gnomish.status

import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.EscalationKind
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TokenUsage
import com.github.oinsio.gnomish.domain.engine.UsageFold
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.Snapshots
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.Unpriced
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import java.time.Instant
import spock.lang.Specification

/**
 * {@link TaskSummary#of} is the one construction of the summary's facts (design D4 of
 * fix-untruthful-operator-reports): it derives the stage, the stage's attempts, the pickup's usage
 * as the difference of the final totals and the baseline (D2), the task's usage, and the
 * escalation kind's word from its one owner (D7). {@link TaskSummary#withoutState} claims the
 * outcome, the park reason and the wall time only (D14).
 *
 * <p>FR4, FR5, FR8 of fix-untruthful-operator-reports.
 */
class TaskSummarySpec extends Specification {

    private static final TokenUsage FIRST = new TokenUsage(1, 2, 3, 4)
    private static final TokenUsage SECOND = new TokenUsage(10, 20, 30, 40)

    /** A round token other than the fixture's, so the fold counts the later round as a new one. */
    private static final RoundToken LATER_ROUND = RoundToken.of('fedcba9876543210fedcba9876543210fedcba98')

    private static UsageSnapshot plusRound(UsageSnapshot snapshot, TokenUsage tokens) {
        def round = AttemptRecords.identified(AttemptRecords.TASK_ID, AttemptRecords.STAGE, LATER_ROUND, 1,
                AttemptRecord.Result.PASSED, Instant.EPOCH, [], new ExecutorUsage(null, [], Unpriced.of(['sonnet': tokens])),
                [], Stop.none())
        UsageFold.fold(snapshot, round)
    }

    private static TaskState state(Position position, int attempts, UsageSnapshot totals) {
        StartStates.inFirstVisit(position, attempts, [], totals, ExecutorVersions.none())
    }

    // FR4, FR5: the pickup's usage is what the final totals hold beyond the baseline; the task's is the totals
    def "a returned task's summary separates the pickup's usage from the task's"() {
        given: 'a task that spent one round in an earlier pickup and one more in this one'
        def before = Snapshots.executed(['sonnet': FIRST])
        def after = plusRound(before, SECOND)

        when:
        def summary = TaskSummary.of(TaskSummary.Outcome.DELIVERED, null, null,
                state(new Position.AtStage('review'), 2, after), new PickupBaseline(before), Duration.ofSeconds(9))

        then:
        summary.outcome() == TaskSummary.Outcome.DELIVERED
        summary.parkReason() == null
        summary.stage() == 'review'
        summary.stageAttempts() == 2
        summary.wall() == Duration.ofSeconds(9)

        and: 'the pickup holds only its own round'
        summary.pickupUsage() == UsageFold.since(before, after)
        summary.pickupUsage().rounds() == 1
        UsageFold.byModel(summary.pickupUsage()) == ['sonnet': SECOND]

        and: 'the task holds both'
        summary.taskUsage() == after
        summary.taskUsage().rounds() == 2
    }

    // FR5, D2: a pickup with no engine run has spent nothing, and the task's figures stay as recorded
    def "a pickup with no engine run has empty pickup usage and the task's totals unchanged"() {
        given:
        def totals = Snapshots.executed(['sonnet': FIRST])

        when:
        def summary = TaskSummary.of(TaskSummary.Outcome.AWAITING_HUMAN, 'INFRA', null,
                state(new Position.AtStage('build'), 0, totals), PickupBaseline.noEngineRun(totals), Duration.ZERO)

        then:
        summary.pickupUsage().rounds() == 0
        UsageFold.byModel(summary.pickupUsage()) == [:]
        summary.taskUsage() == totals
        summary.parkReason() == 'INFRA'
        summary.escalationKind() == null
    }

    // FR5, NFR-R2: a baseline the totals do not extend is a broken record, refused rather than summarized
    def "a baseline beyond the final totals is refused"() {
        given:
        def before = plusRound(Snapshots.executed(['sonnet': FIRST]), SECOND)

        when:
        TaskSummary.of(TaskSummary.Outcome.DELIVERED, null, null,
                state(new Position.PipelineEnd(), 0, UsageSnapshot.EMPTY), new PickupBaseline(before), Duration.ZERO)

        then:
        thrown(IllegalArgumentException)
    }

    // FR3 of harden-logging-observability; FR1 of make-checkpoint-gate-durable: the stage per position
    def "the stage of #position is #expected"() {
        expect:
        TaskSummary.of(TaskSummary.Outcome.DELIVERED, null, null, state(position, 1, UsageSnapshot.EMPTY),
                PickupBaseline.noEngineRun(UsageSnapshot.EMPTY), Duration.ZERO).stage() == expected

        where:
        position | expected
        new Position.AtStage('implement') | 'implement'
        new Position.AwaitingApproval('release') | 'release'
        new Position.PipelineEnd() | null
    }

    // FR8, D11 row 3: the kind is the owner's word for the report, never a word of the caller's
    def "an escalation names its kind by EscalationKind's word"() {
        when:
        def summary = TaskSummary.of(TaskSummary.Outcome.AWAITING_HUMAN, 'ESCALATION', report,
                state(new Position.AtStage('implement'), 3, UsageSnapshot.EMPTY),
                PickupBaseline.noEngineRun(UsageSnapshot.EMPTY), Duration.ZERO)

        then:
        summary.escalationKind() == EscalationKind.word(report)
        summary.escalationKind() == expected

        where:
        report | expected
        new EscalationReport.AttemptsExhausted(3) | 'attemptsExhausted'
        new EscalationReport.DecisionNeeded(UntrustedText.agent('Q?'), ConsultOptions.ofGnome([])) | 'decisionNeeded'
    }

    // FR4, FR5; FR16, D14 of fix-untruthful-operator-reports: a result with no state claims the
    //     outcome, the park reason and the wall time only — zero rounds for the pickup and the task
    def "a summary without a state names #outcome and no stage, no attempts and no usage"() {
        when:
        def summary = TaskSummary.withoutState(outcome, parkReason, Duration.ofSeconds(42))

        then:
        summary.outcome() == outcome
        summary.parkReason() == parkReason
        summary.escalationKind() == null
        summary.stage() == null
        summary.stageAttempts() == 0
        summary.wall() == Duration.ofSeconds(42)
        summary.pickupUsage() == UsageSnapshot.EMPTY
        summary.taskUsage() == UsageSnapshot.EMPTY

        where:
        outcome | parkReason
        TaskSummary.Outcome.ABORTED | null
        TaskSummary.Outcome.AWAITING_HUMAN | 'INFRA'
    }

    // FR3 of harden-logging-observability: a negative wall time is refused on both ways in
    def "a negative wall time is refused"() {
        when:
        construct()

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains('wall')

        where:
        construct << [
            {
                -> TaskSummary.withoutState(TaskSummary.Outcome.ABORTED, null, Duration.ofSeconds(-1))
            },
            {
                ->
                TaskSummary.of(TaskSummary.Outcome.DELIVERED, null, null,
                state(new Position.PipelineEnd(), 0, UsageSnapshot.EMPTY),
                PickupBaseline.noEngineRun(UsageSnapshot.EMPTY), Duration.ofMillis(-1))
            }
        ]
    }
}
