package com.github.oinsio.gnomish.serveobservability.writer

import ch.qos.logback.classic.Level
import com.fasterxml.jackson.databind.ObjectMapper
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TokenUsage
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.Snapshots
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.Unpriced
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.serveobservability.InstanceInfo
import com.github.oinsio.gnomish.serveobservability.RunSummaryAccumulator
import com.github.oinsio.gnomish.status.PickupBaseline
import com.github.oinsio.gnomish.status.TaskSummary
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import spock.lang.Specification
import spock.lang.TempDir

/**
 * {@link RunSummaryLedgerWriter}: the drain-completion write point for the ledger's {@code
 * runSummary} line (design D6, FR13) — {@link RunSummaryLedgerWriter#write} assembles the line
 * from a {@link RunSummaryAccumulator}'s totals and appends it through the shared {@link
 * RotatingLedgerAppender}, writing exactly one line per call.
 *
 * <p>Implements FR13, D6 of add-serve-observability.
 */
class RunSummaryLedgerWriterSpec extends Specification implements RotatingLedgerAppenderFixture {

    @TempDir
    Path homeDir

    /** The instance's serve directory, not yet created, inside the temporary folder. */
    private Path serveDir() {
        homeDir.resolve('serve')
    }

    private static final InstanceInfo INSTANCE = new InstanceInfo('gnomish-ab12cd', 'worker-1', '0.1.0')
    private static final ObjectMapper JSON = new ObjectMapper()

    private RunSummaryLedgerWriter writer(Instant now) {
        def appender = ledgerAppenderFor(serveDir(), now)
        return new RunSummaryLedgerWriter(appender, INSTANCE, Clock.fixed(now, ZoneOffset.UTC))
    }

    private Path fileFor(Instant now) {
        return ledgerFileFor(serveDir(), now)
    }

    private static TaskState delivered(Map<String, TokenUsage> tokensByModel) {
        return StartStates.inFirstVisit(new Position.AtStage('build'), 0, [], Snapshots.executed(tokensByModel), ExecutorVersions.none())
    }

    // Scenario: observability/serve-observability / Drain boundary gets a summary
    def "write appends exactly one runSummary line aggregating the accumulator's totals"() {
        given:
        def startedAt = Instant.parse('2026-08-03T10:00:00Z')
        def finishedAt = Instant.parse('2026-08-03T10:05:30Z')
        def accumulator = new RunSummaryAccumulator()
        accumulator.record(TaskSummary.of(TaskSummary.Outcome.DELIVERED, null, null,
                delivered(['claude-x': new TokenUsage(100L, 50L, 10L, 5L)]), new PickupBaseline(UsageSnapshot.EMPTY),
                Duration.ZERO))

        when:
        writer(finishedAt).write(accumulator, startedAt)

        then:
        def lines = Files.readString(fileFor(finishedAt)).split('\n').findAll {
            !it.isBlank()
        }
        lines.size() == 1
        def json = JSON.readTree(lines[0])
        json.get('type').asText() == 'runSummary'
        json.get('startedAt').asText() == '2026-08-03T10:00:00Z'
        json.get('finishedAt').asText() == '2026-08-03T10:05:30Z'
        json.get('wallMillis').asLong() == 330_000L
        json.get('counts').get('delivered').asInt() == 1
        json.get('pickupTokensByModel').get('claude-x').get('input').asLong() == 100L
    }

    // NFR-R1: a write failure (a blocked ledger directory) must never escape write() and crash
    // the drain run it is completing.
    //
    // FR15 of harden-logging-observability: the drain run's one summary line is gone, so the
    // swallow leaves an ERROR carrying the catalog code.
    def "swallows an IOException from a blocked ledger directory, leaving an ERROR trace"() {
        given:
        def now = Instant.parse('2026-08-03T09:00:00Z')
        Files.writeString(serveDir(), 'not a directory')
        def logs = LogCaptureSupport.attach(RunSummaryLedgerWriter)

        when:
        writer(now).write(new RunSummaryAccumulator(), now)

        then:
        noExceptionThrown()
        def event = logs.list.find {
            it.formattedMessage.startsWith(OperatorEvent.RUN_SUMMARY_LEDGER_APPEND_FAILED.head())
        }
        event != null
        event.level == Level.ERROR

        cleanup:
        logs.detach()
    }

    def "write appends a zero-outcome runSummary line for an accumulator with nothing recorded"() {
        given:
        def now = Instant.parse('2026-08-03T09:00:00Z')

        when:
        writer(now).write(new RunSummaryAccumulator(), now)

        then:
        def lines = Files.readString(fileFor(now)).split('\n').findAll {
            !it.isBlank()
        }
        lines.size() == 1
        def json = JSON.readTree(lines[0])
        json.get('counts').get('delivered').asInt() == 0
        json.get('counts').get('awaitingHuman').asInt() == 0
        json.get('pickupTokensByModel').isEmpty()
    }
}
