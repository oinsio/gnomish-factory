package com.github.oinsio.gnomish.serveobservability

import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import java.time.Instant
import spock.lang.Specification

/**
 * {@link TaskOutcomeLine}: the ledger {@code taskOutcome} line's own validation (FR11) —
 * {@code taskId} must not be blank, {@code parkReason} must be set iff {@code outcome} is
 * {@link TaskOutcome#AWAITING_HUMAN}, {@code stageAttempts}/{@code wallMillis}/{@code
 * pickupRounds} must not be negative, and the pickup's rounds never exceed the task's. Assembly from a {@link com.github.oinsio.gnomish.app.take.TakeResult} is covered
 * separately by {@code TaskOutcomeLineAssemblerSpec}; this spec exercises the record's own
 * compact-constructor guards directly.
 *
 * <p>Implements FR11 of add-serve-observability; FR6 of fix-untruthful-operator-reports.
 */
class TaskOutcomeLineSpec extends Specification {

    private static final InstanceInfo INSTANCE = new InstanceInfo('gnomish-ab12cd', 'worker-1', '0.1.0')
    private static final Instant STARTED = Instant.parse('2026-08-03T10:00:00Z')
    private static final Instant FINISHED = Instant.parse('2026-08-03T10:05:00Z')

    private static TaskOutcomeLine line(String taskId, TaskOutcome outcome, ParkReason parkReason,
            int stageAttempts, long wallMillis) {
        rounds(taskId, outcome, parkReason, stageAttempts, wallMillis, 0, 0)
    }

    private static TaskOutcomeLine rounds(String taskId, TaskOutcome outcome, ParkReason parkReason,
            int stageAttempts, long wallMillis, int pickupRounds, int taskRounds) {
        new TaskOutcomeLine(INSTANCE, taskId, outcome, parkReason, 'build', stageAttempts, STARTED, FINISHED,
                wallMillis, pickupRounds, [:], taskRounds, [:])
    }

    def "rejects a blank taskId"() {
        when:
        line(taskId, TaskOutcome.DELIVERED, null, 1, 1000L)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('TaskOutcomeLine.taskId')

        where:
        taskId << ['', '   ']
    }

    def "rejects a parkReason when outcome is not AWAITING_HUMAN"() {
        when:
        line('PROJ-1', TaskOutcome.DELIVERED, ParkReason.ESCALATION, 1, 1000L)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('TaskOutcomeLine.parkReason')
    }

    def "rejects a missing parkReason when outcome is AWAITING_HUMAN"() {
        when:
        line('PROJ-1', TaskOutcome.AWAITING_HUMAN, null, 1, 1000L)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('TaskOutcomeLine.parkReason')
    }

    def "accepts a parkReason exactly when outcome is AWAITING_HUMAN"() {
        when:
        def result = line('PROJ-1', TaskOutcome.AWAITING_HUMAN, ParkReason.CHECKPOINT, 1, 1000L)

        then:
        result.parkReason() == ParkReason.CHECKPOINT
    }

    def "rejects a negative stageAttempts"() {
        when:
        line('PROJ-1', TaskOutcome.DELIVERED, null, -1, 1000L)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('TaskOutcomeLine.stageAttempts')
    }

    // FR6 of fix-untruthful-operator-reports: the pickup's rounds are a part of the task's
    def "rejects pickupRounds that are #why"() {
        when:
        rounds('PROJ-1', TaskOutcome.DELIVERED, null, 0, 1000L, pickup, task)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains(message)

        where:
        why | pickup | task || message
        'negative' | -1 | 0 || 'TaskOutcomeLine.pickupRounds must not be negative'
        'more than the task\'s' | 3 | 2 || 'TaskOutcomeLine.pickupRounds must not exceed taskRounds'
    }

    def "accepts a pickup that recorded every round of the task, or none of them"() {
        expect:
        rounds('PROJ-1', TaskOutcome.DELIVERED, null, 0, 0L, pickup, task).pickupRounds() == pickup

        where:
        pickup | task
        2 | 2
        0 | 3
        0 | 0
    }

    def "copies the two token maps, so a later change to the caller's map changes no line"() {
        given:
        def pickupTokens = ['m': new LedgerTokenUsage(1, 2, 3, 4)]
        def taskTokens = ['m': new LedgerTokenUsage(5, 6, 7, 8)]
        def built = new TaskOutcomeLine(INSTANCE, 'PROJ-1', TaskOutcome.DELIVERED, null, 'build', 0, STARTED, FINISHED,
                0L, 1, pickupTokens, 2, taskTokens)

        when:
        pickupTokens.clear()
        taskTokens.clear()

        then:
        built.pickupTokensByModel() == ['m': new LedgerTokenUsage(1, 2, 3, 4)]
        built.taskTokensByModel() == ['m': new LedgerTokenUsage(5, 6, 7, 8)]
    }

    def "rejects a negative wallMillis"() {
        when:
        line('PROJ-1', TaskOutcome.DELIVERED, null, 1, -1L)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('TaskOutcomeLine.wallMillis')
    }
}
