package com.github.oinsio.gnomish.status

import ch.qos.logback.classic.spi.ILoggingEvent
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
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
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.time.Duration
import java.time.Instant
import spock.lang.Specification

/**
 * The usage half of the canonical task summary line (FR4, FR5 of fix-untruthful-operator-reports):
 * the stage's attempts, the pickup's rounds, wall time and tokens, and the task's rounds and tokens,
 * each under the name of its scope (D1), in the one text form of usage, {@link UsageText}
 * (D9). The outcome, reason and kind half is {@link AnchorLogSummarySpec}'s.
 */
class AnchorLogSummaryUsageSpec extends Specification {

    private LogCaptureSupport capture

    def setup() {
        capture = LogCaptureSupport.attach(AnchorLog)
    }

    def cleanup() {
        capture.detach()
    }

    // FR3: unreported tokens are stated as unreported — never fabricated as zeros
    def "token usage renders per model, and an empty map says unreported"() {
        when:
        AnchorLog.taskSummary(summary(
                        TaskSummary.Outcome.DELIVERED, null, new Position.AtStage('review'), 1, Duration.ofSeconds(3),
                        ['sonnet': new TokenUsage(10, 20, 30, 40)]))
        AnchorLog.taskSummary(summary(
                        TaskSummary.Outcome.DELIVERED, null, new Position.AtStage('review'), 1, Duration.ofSeconds(3), [:]))

        then:
        List<ILoggingEvent> events = capture.list
        events[0].formattedMessage.endsWith('; task: rounds=1, tokens={sonnet=10/20/30/40}')
        events[1].formattedMessage.endsWith('; task: rounds=0, tokens=unreported')
    }

    // FR4, D1 of fix-untruthful-operator-reports: every number is named by its scope
    // Scenario: observability/factory-logging / A delivered task states its rounds, not a reset counter
    def "FR4: a delivered task's line names the stage's attempts, the pickup's rounds and the task's rounds"() {
        given: 'three rounds, all in this pickup, the last stage visited once'
        def totals = rounds(UsageSnapshot.EMPTY, 3, A)

        when:
        AnchorLog.taskSummary(TaskSummary.of(TaskSummary.Outcome.DELIVERED, null, null,
                state(new Position.PipelineEnd(), 1, totals), new PickupBaseline(UsageSnapshot.EMPTY), Duration.ofSeconds(4)))

        then:
        capture.list[0].formattedMessage == 'task summary: outcome=delivered, stage=pipelineEnd, stageAttempts=1,' +
                ' pickup: rounds=3, wall=4 s, tokens={sonnet=3/6/9/12}; task: rounds=3, tokens={sonnet=3/6/9/12}'
    }

    // FR4, FR5: the pickup's figures are its own; the task's are the whole record
    // Scenario: observability/factory-logging / A returned task separates the pickup from the task
    def "FR5: a returned task's line names the pickup's three rounds and the task's five"() {
        given: 'two rounds of an earlier pickup, three of this one'
        def before = rounds(UsageSnapshot.EMPTY, 2, A)
        def after = rounds(before, 3, B, 2)

        when:
        AnchorLog.taskSummary(TaskSummary.of(TaskSummary.Outcome.DELIVERED, null, null,
                state(new Position.PipelineEnd(), 1, after), new PickupBaseline(before), Duration.ofSeconds(4)))

        then:
        String message = capture.list[0].formattedMessage
        message.contains(', pickup: rounds=3, wall=4 s, tokens={sonnet=30/60/90/120};')
        message.endsWith('; task: rounds=5, tokens={sonnet=32/64/96/128}')
    }

    // FR5: a pickup that ran no engine claims nothing, and the task keeps what it recorded
    // Scenario: observability/factory-logging / A pickup in which no engine ran has spent nothing
    def "FR5: a pickup in which no engine ran names zero rounds and no tokens, and the task's figures"() {
        given:
        def totals = rounds(UsageSnapshot.EMPTY, 2, A)

        when:
        AnchorLog.taskSummary(TaskSummary.of(TaskSummary.Outcome.AWAITING_HUMAN, 'INFRA', null,
                state(new Position.AtStage('build'), 0, totals), PickupBaseline.noEngineRun(totals), Duration.ZERO))

        then:
        String message = capture.list[0].formattedMessage
        message.contains(', pickup: rounds=0, wall=0 s, tokens=unreported;')
        message.endsWith('; task: rounds=2, tokens={sonnet=2/4/6/8}')
    }

    private static final TokenUsage A = new TokenUsage(1, 2, 3, 4)
    private static final TokenUsage B = new TokenUsage(10, 20, 30, 40)

    /** {@code count} more rounds folded onto {@code base}, each with its own round token and {@code tokens}. */
    private static UsageSnapshot rounds(UsageSnapshot base, int count, TokenUsage tokens, int firstIndex = 0) {
        (0..<count).inject(base) { UsageSnapshot snapshot, int i ->
            def token = RoundToken.of(String.format('%040x', firstIndex + i + 1))
            UsageFold.fold(snapshot, AttemptRecords.identified(AttemptRecords.TASK_ID, AttemptRecords.STAGE, token,
                    firstIndex + i, AttemptRecord.Result.PASSED, Instant.EPOCH, [],
                    new ExecutorUsage(null, [], Unpriced.of(['sonnet': tokens])), [], Stop.none()))
        }
    }

    private static TaskState state(Position position, int attempts, UsageSnapshot totals) {
        StartStates.inFirstVisit(position, attempts, [], totals, ExecutorVersions.none())
    }

    /** A summary through the one factory, its task usage the given tokens, nothing spent in the pickup. */
    private static TaskSummary summary(TaskSummary.Outcome outcome, String parkReason, Position position, int attempts,
            Duration wall, Map<String, TokenUsage> tokens) {
        def totals = tokens.isEmpty() ? UsageSnapshot.EMPTY : Snapshots.executed(tokens)
        TaskSummary.of(outcome, parkReason, null, state(position, attempts, totals), PickupBaseline.noEngineRun(totals), wall)
    }
}
