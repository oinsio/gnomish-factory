package com.github.oinsio.gnomish.serveobservability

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
import com.github.oinsio.gnomish.status.PickupBaseline
import com.github.oinsio.gnomish.status.TaskSummary
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import spock.lang.Specification

/**
 * {@link RunSummaryAccumulator}: the drain run's in-memory {@code runSummary} accumulator
 * (design D6, FR13) — counts each {@link TaskSummary} it is fed by its outcome and adds its
 * pickup's tokens per model through the fold, so a task's rounds recorded before the pickup are not
 * the run's (FR15, D5 as amended, D11 row 2 of fix-untruthful-operator-reports).
 *
 * <p>Implements FR13, D6 of add-serve-observability; FR15 of fix-untruthful-operator-reports.
 */
class RunSummaryAccumulatorSpec extends Specification {

    private static final TokenUsage EARLIER = new TokenUsage(1000L, 900L, 800L, 700L)

    /** {@code before} with one more round whose executor reported {@code tokensByModel}. */
    private static UsageSnapshot plus(UsageSnapshot before, Map<String, TokenUsage> tokensByModel) {
        // A token of its own: the fold skips a round whose token the snapshot already went through.
        def round = AttemptRecords.identified(AttemptRecords.TASK_ID, AttemptRecords.STAGE,
                RoundToken.of('fedcba9876543210fedcba9876543210fedcba98'), 1, AttemptRecord.Result.PASSED, Instant.EPOCH, [],
                new ExecutorUsage(null, [], Unpriced.of(tokensByModel)), [], Stop.none())
        return UsageFold.fold(before, round)
    }

    /** A summary whose pickup started from {@code baseline} and ended at {@code totals}. */
    private static TaskSummary summary(TaskSummary.Outcome outcome, UsageSnapshot baseline, UsageSnapshot totals) {
        def state = StartStates.inFirstVisit(new Position.AtStage('build'), 1, [], totals, ExecutorVersions.none())
        return TaskSummary.of(outcome, null, null, state, new PickupBaseline(baseline), Duration.ZERO)
    }

    /** A summary of a pickup that spent {@code tokensByModel} on a task with no earlier round. */
    private static TaskSummary fresh(Map<String, TokenUsage> tokensByModel) {
        return summary(TaskSummary.Outcome.DELIVERED, UsageSnapshot.EMPTY, Snapshots.executed(tokensByModel))
    }

    def "counts each of the four terminal outcomes and starts at zero"() {
        given:
        def accumulator = new RunSummaryAccumulator()

        expect:
        accumulator.counts() == new OutcomeCounts(0, 0, 0, 0)

        when:
        TaskSummary.Outcome.values().each {
            accumulator.record(summary(it, UsageSnapshot.EMPTY, UsageSnapshot.EMPTY))
        }
        accumulator.record(summary(TaskSummary.Outcome.REVOKED, UsageSnapshot.EMPTY, UsageSnapshot.EMPTY))

        then:
        accumulator.counts() == new OutcomeCounts(1, 1, 1, 2)
    }

    def "sums the pickups' tokens across multiple recorded summaries, per model"() {
        given:
        def accumulator = new RunSummaryAccumulator()
        // Every field is non-zero on both sides: a zero addend would make addition and subtraction
        // produce the same result, hiding a PIT addition-replaced-with-subtraction mutant.
        def first = fresh(['claude-x': new TokenUsage(100L, 50L, 10L, 5L)])
        def second = fresh(['claude-x': new TokenUsage(20L, 5L, 3L, 1L), 'claude-y': new TokenUsage(7L, 3L, 2L, 4L)])

        when:
        accumulator.record(first)
        accumulator.record(second)

        then:
        accumulator.pickupTokensByModel() == [
            'claude-x': new LedgerTokenUsage(120L, 55L, 13L, 6L),
            'claude-y': new LedgerTokenUsage(7L, 3L, 2L, 4L),
        ]
    }

    // FR15 of fix-untruthful-operator-reports: the task's rounds before the pickup are not the run's
    def "adds the pickup's usage, never the task's totals"() {
        given:
        def accumulator = new RunSummaryAccumulator()
        def baseline = Snapshots.executed(['claude-x': EARLIER])
        def totals = plus(baseline, ['claude-x': new TokenUsage(3L, 2L, 1L, 4L)])

        when:
        accumulator.record(summary(TaskSummary.Outcome.AWAITING_HUMAN, baseline, totals))

        then:
        accumulator.counts() == new OutcomeCounts(0, 1, 0, 0)
        accumulator.pickupTokensByModel() == ['claude-x': new LedgerTokenUsage(3L, 2L, 1L, 4L)]
    }

    // D6 / FR13: slots finish concurrently and feed one shared accumulator beside DrainReport, so
    // record() is called from many slot threads at once. The synchronized record/read points must
    // serialize every counter ++ and token merge — drop `synchronized` and the burst under-counts.
    def "concurrent record() from many threads loses no count or token"() {
        given:
        def accumulator = new RunSummaryAccumulator()
        def threadCount = 20
        def recordsPerThread = 50
        def total = threadCount * recordsPerThread
        ExecutorService pool = Executors.newFixedThreadPool(threadCount)
        def ready = new CountDownLatch(threadCount)
        def go = new CountDownLatch(1)

        when:
        def futures = (0..<threadCount).collect { t ->
            pool.submit({
                ready.countDown()
                go.await()
                (0..<recordsPerThread).each {
                    accumulator.record(fresh(['claude-x': new TokenUsage(1L, 1L, 1L, 1L)]))
                }
            } as Runnable)
        }
        ready.await()
        go.countDown()
        futures.each { it.get(30, TimeUnit.SECONDS) }
        pool.shutdown()

        then:
        accumulator.counts() == new OutcomeCounts(total, 0, 0, 0)
        accumulator.pickupTokensByModel() == ['claude-x': new LedgerTokenUsage(total, total, total, total)]
    }

    // FR16, D14 of fix-untruthful-operator-reports: a summary with no state is counted under its
    //     outcome and adds no tokens
    def "a summary with no state counts its outcome and adds no tokens"() {
        given:
        def accumulator = new RunSummaryAccumulator()
        accumulator.record(fresh(['sonnet': new TokenUsage(1, 2, 3, 4)]))

        when:
        accumulator.record(TaskSummary.withoutState(TaskSummary.Outcome.ABORTED, null, Duration.ZERO))
        accumulator.record(TaskSummary.withoutState(TaskSummary.Outcome.AWAITING_HUMAN, 'INFRA', Duration.ZERO))

        then:
        accumulator.counts() == new OutcomeCounts(1, 1, 1, 0)
        accumulator.pickupTokensByModel() == ['sonnet': LedgerTokenUsage.of(new TokenUsage(1, 2, 3, 4))]
    }
}
