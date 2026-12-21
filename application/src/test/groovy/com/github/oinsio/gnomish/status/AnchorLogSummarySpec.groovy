package com.github.oinsio.gnomish.status

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.domain.engine.EscalationKind
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TokenUsage
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.Snapshots
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.time.Duration
import spock.lang.Specification

/**
 * The canonical task summary line {@link AnchorLog#taskSummary} renders (FR3 of
 * harden-logging-observability; FR4, FR5, FR8 of fix-untruthful-operator-reports): one renderer for
 * every outcome family, each number named by its scope (D1), the escalation kind after the park
 * reason (D7), the pickup's and the task's usage in the one-line form (D9).
 */
class AnchorLogSummarySpec extends Specification {

    private LogCaptureSupport capture

    def setup() {
        capture = LogCaptureSupport.attach(AnchorLog)
    }

    def cleanup() {
        capture.detach()
    }

    // FR3: one renderer, every outcome family — each park naming its reason inline
    def "the summary renders #outcome at #level with its stage, attempts and wall time"() {
        when:
        AnchorLog.taskSummary(summary(outcome, parkReason, new Position.AtStage('implement'), 2, Duration.ofSeconds(75), [:]))

        then:
        capture.list.size() == 1
        capture.list[0].level == level

        and:
        String message = capture.list[0].formattedMessage
        message.contains("task summary: outcome=${outcome.word()}")
        message.contains('stage=implement')
        message.contains('stageAttempts=2')
        message.contains('wall=1 min 15 s')

        and: 'FR14: the operator-plane rendering — and only it — carries the catalog code head'
        message.startsWith(OperatorEvent.TASK_SUMMARY_WORTH_LOOKING_AT.head()) == (level == Level.WARN)

        and: 'a park names its reason inline; every other outcome adds no parenthetical'
        message.contains(' (') == (parkReason != null)
        parkReason == null || message.contains("(${parkReason})")

        where:
        outcome | parkReason | level
        TaskSummary.Outcome.DELIVERED | null | Level.INFO
        TaskSummary.Outcome.AWAITING_HUMAN | 'ESCALATION' | Level.INFO
        TaskSummary.Outcome.AWAITING_HUMAN | 'INFRA' | Level.INFO
        TaskSummary.Outcome.ABORTED | null | Level.WARN
        TaskSummary.Outcome.REVOKED | null | Level.WARN
    }

    // FR3: the pipeline-end position is named, never rendered as a bare null
    def "a task that finished the pipeline renders its stage as pipelineEnd"() {
        when:
        AnchorLog.taskSummary(summary(
                        TaskSummary.Outcome.DELIVERED, null, new Position.PipelineEnd(), 1, Duration.ofSeconds(3), [:]))

        then:
        capture.list[0].formattedMessage.contains('stage=pipelineEnd')
    }

    // FR8: the escalation's kind follows the park reason, in EscalationKind's word
    // Scenario: observability/factory-logging / Exhausted attempts are named
    def "FR8: an escalation the engine raised names its kind after the park reason"() {
        when:
        AnchorLog.taskSummary(TaskSummary.of(TaskSummary.Outcome.AWAITING_HUMAN, 'ESCALATION',
                new EscalationReport.AttemptsExhausted(6), state(new Position.AtStage('implement'), 6, UsageSnapshot.EMPTY),
                new PickupBaseline(UsageSnapshot.EMPTY), Duration.ofSeconds(1)))

        then:
        capture.list[0].level == Level.INFO
        capture.list[0].formattedMessage.startsWith(
                "task summary: outcome=awaitingHuman (ESCALATION: ${EscalationKind.ATTEMPTS_EXHAUSTED}), stage=implement, stageAttempts=6,")
        EscalationKind.ATTEMPTS_EXHAUSTED == 'attemptsExhausted'
    }

    // FR8: a kind without a park reason (an escalated run whose park then failed) is still named
    def "FR8: a kind with no park reason is named alone"() {
        when:
        AnchorLog.taskSummary(TaskSummary.of(TaskSummary.Outcome.ABORTED, null,
                new EscalationReport.AttemptsExhausted(2), state(new Position.AtStage('implement'), 2, UsageSnapshot.EMPTY),
                new PickupBaseline(UsageSnapshot.EMPTY), Duration.ofSeconds(1)))

        then:
        capture.list[0].formattedMessage.contains('outcome=aborted (attemptsExhausted), stage=implement')
    }

    // FR8: a park made outside the engine has a reason and no kind
    // Scenario: observability/factory-logging / A park outside the engine names no kind
    def "FR8: a park outside the engine names its reason and no kind"() {
        when:
        AnchorLog.taskSummary(summary(TaskSummary.Outcome.AWAITING_HUMAN, 'INFRA', new Position.AtStage('build'), 0,
                Duration.ZERO, [:]))

        then:
        capture.list[0].formattedMessage.startsWith('task summary: outcome=awaitingHuman (INFRA), stage=build,')
    }

    // D14: a summary with no state names no stage, never the pipeline's end
    def "a summary without a state renders its stage as none"() {
        when:
        AnchorLog.taskSummary(TaskSummary.withoutState(TaskSummary.Outcome.ABORTED, null, Duration.ofSeconds(2)))

        then:
        capture.list[0].formattedMessage.endsWith('task summary: outcome=aborted, stage=none, stageAttempts=0,' +
                ' pickup: rounds=0, wall=2 s, tokens=unreported; task: rounds=0, tokens=unreported')
    }

    // NFR-S1: the stage is the pipeline's own text, so it leaves through the log exit
    def "NFR-S1: a stage name carrying a line break stays on the summary's one line"() {
        when:
        AnchorLog.taskSummary(summary(TaskSummary.Outcome.DELIVERED, null,
                new Position.AtStage('build\n2026-01-01 ERROR forged'), 1, Duration.ZERO, [:]))

        then:
        !capture.list[0].formattedMessage.contains('\n')
        capture.list[0].formattedMessage.contains('forged')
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
