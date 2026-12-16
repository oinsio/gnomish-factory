package com.github.oinsio.gnomish.testsupport

import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.serveobservability.InstanceInfo
import com.github.oinsio.gnomish.serveobservability.LedgerTokenUsage
import com.github.oinsio.gnomish.serveobservability.TaskOutcome
import com.github.oinsio.gnomish.serveobservability.TaskOutcomeLine
import com.github.oinsio.gnomish.serveobservability.json.LedgerJsonMapper
import java.time.Instant

/**
 * {@code taskOutcome} ledger lines for the dashboard's reader specs: a current line is written by
 * the real {@link LedgerJsonMapper}, never typed by hand, and the older format is one line a factory
 * wrote before {@code pickupTokensByModel} existed, committed under the test resources (the {@code
 * task-100} line of the ledger reference before fix-untruthful-operator-reports).
 *
 * FR6, FR7 of fix-untruthful-operator-reports (design D5, D10: the reader end of the
 * {@code LedgerJsonMapper} ↔ {@code LedgerAggregator} pair).
 */
class TaskOutcomeLedgerLines {

    static final String OLDER_FORMAT_RESOURCE = '/dashboard/ledger-taskoutcome-older-format.jsonl'

    private static final LedgerJsonMapper MAPPER = new LedgerJsonMapper()

    /** A current line whose pickup spent {@code pickupTokens} and whose task, so far, as much. */
    static String line(String outcome, Map<String, LedgerTokenUsage> pickupTokens) {
        line('task-1', outcomeOf(outcome), pickupTokens, pickupTokens)
    }

    /** A current line of {@code taskId}, with the pickup's and the task's tokens apart. */
    static String line(
            String taskId, TaskOutcome outcome,
            Map<String, LedgerTokenUsage> pickupTokens, Map<String, LedgerTokenUsage> taskTokens) {
        def parkReason = outcome == TaskOutcome.AWAITING_HUMAN ? ParkReason.ESCALATION : null
        MAPPER.serialize(new TaskOutcomeLine(
                        new InstanceInfo('gnomish-factory-x7k2q1', 'worker-1.internal', '1.0.0'), taskId, outcome,
                        parkReason, null, 1, Instant.parse('2026-08-06T09:00:00Z'), Instant.parse('2026-08-06T09:05:00Z'),
                        300_000L, 1, pickupTokens, 2, taskTokens))
    }

    /** The committed line of the older format: {@code tokensByModel} and no {@code pickupTokensByModel}. */
    static String olderFormatLine() {
        TaskOutcomeLedgerLines.getResourceAsStream(OLDER_FORMAT_RESOURCE).getText('UTF-8').trim()
    }

    /** {@code input} tokens of one model, every other kind zero. */
    static Map<String, LedgerTokenUsage> inputOf(String model, long input) {
        [(model): new LedgerTokenUsage(input, 0L, 0L, 0L)]
    }

    private static TaskOutcome outcomeOf(String wire) {
        switch (wire) {
            case 'delivered': return TaskOutcome.DELIVERED
            case 'awaitingHuman': return TaskOutcome.AWAITING_HUMAN
            case 'aborted': return TaskOutcome.ABORTED
            case 'revoked': return TaskOutcome.REVOKED
            default: throw new IllegalArgumentException("no outcome ${wire}")
        }
    }
}
