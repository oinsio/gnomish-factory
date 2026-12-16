package com.github.oinsio.gnomish.adapter.tracker

import ch.qos.logback.classic.Level
import com.fasterxml.jackson.databind.JsonNode
import com.github.oinsio.gnomish.app.take.RecordedStateRead
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

/**
 * The identity of design D11 of fix-untruthful-operator-reports, row "UsageFold.since with the
 * baseline holder", at its drain-run consumer: on a real repository, a real {@code serve --drain}
 * run ({@link PickupLedgerWorld}: the real slot runner, ledger writers and {@code LedgerJsonMapper})
 * writes one {@code runSummary} line whose {@code pickupTokensByModel}, read from the ledger file,
 * equals the sum of the {@code pickupTokensByModel} of the run's own {@code taskOutcome} lines —
 * for a task with rounds recorded before the run, and for a task parked, returned and delivered
 * within it. Adding the task's totals instead books the earlier rounds on the run, and a task
 * taken twice twice.
 *
 * <p>FR15 of fix-untruthful-operator-reports (D5 as amended).
 */
@Timeout(300)
class RunSummaryLedgerIdentitySpec extends Specification implements PickupLedgerWorld {

    @TempDir
    Path tempDir

    def setup() {
        seedReadyTask()
        // The figures are read from the ledger, not the log: only the state read's warning is watched.
        logs.detach()
        logs = LogCaptureSupport.attach(RecordedStateRead, Level.WARN)
    }

    def cleanup() {
        logs.detach()
    }

    /** The one {@code runSummary} line of {@code instanceName}'s run; it follows every outcome line. */
    private JsonNode runSummaryOf(String instanceName) {
        def lines = ledgerLines(instanceName)
        def summaries = lines.findAll {
            it.get('type').asText() == 'runSummary'
        }
        assert summaries.size() == 1
        def types = lines*.get('type')*.asText()
        assert types.lastIndexOf('taskOutcome') <types.indexOf('runSummary')
        summaries[0]
    }

    /** The line's tokens equal the sum over the run's outcome lines, and the retired field is gone. */
    private static void assertSumOf(JsonNode summary, List<JsonNode> outcomes) {
        assert !summary.has('tokensByModel')
        assert tokens(summary, 'pickupTokensByModel') == PickupSummaryLines.sum(outcomes.collect {
            tokens(it, 'pickupTokensByModel')
        })
    }

    // FR15: the earlier pickup's two rounds are the earlier run's, the three of this run are this run's.
    // Scenario: observability/serve-observability / Drain boundary gets a summary
    // Scenario: observability/serve-observability / Rounds recorded before the run are not the run's
    def "FR15: a drain run that delivers a task with two rounds recorded before it sums the three of its own"() {
        given: 'a build stage that fails its check twice, then two stages that pass'
        stages(build: failing(2), test: passing(), ship: passing())

        when: 'an earlier run parks the task after two rounds; the human answers and returns it'
        def earlier = drain('daemon-a')
        replyAndReturn()
        fixTheBuild()

        and: 'this run delivers it after three more'
        def outcomes = drain('daemon-b')

        then: 'the run names its three rounds, the sum of its one outcome line'
        outcomes*.get('outcome')*.asText() == ['delivered']
        outcomes[0].get('taskRounds').asInt() == 5
        def summary = runSummaryOf('daemon-b')
        summary.get('counts').get('delivered').asInt() == 1
        tokens(summary, 'pickupTokensByModel') == rounds(3)
        assertSumOf(summary, outcomes)

        and: 'the earlier run named its own two'
        tokens(runSummaryOf('daemon-a'), 'pickupTokensByModel') == rounds(2)
        assertSumOf(runSummaryOf('daemon-a'), earlier)
    }

    // FR15: one run takes the task twice; each pickup is counted once, so the run names the task's five.
    // Scenario: observability/serve-observability / A task taken twice in one run is counted once
    def "FR15: a drain run that parks a task, has it returned, and delivers it sums each pickup once"() {
        given: 'a build stage that fails its check twice, then two stages that pass'
        stages(build: failing(2), test: passing(), ship: passing())

        and: 'a human who answers and returns the parked task before the feed polls again'
        def humanTracker = new HumanBetweenPollsTracker(inMemory, {
            replyAndReturn()
            fixTheBuild()
        } as Runnable)
        trackerFactory = new FixedTrackerAdapterFactory({ humanTracker })

        when:
        def outcomes = drain('daemon-a')

        then: 'two outcome lines of one run, the park and the delivery'
        outcomes*.get('outcome')*.asText() == ['awaitingHuman', 'delivered']
        outcomes*.get('pickupRounds')*.asInt() == [2, 3]

        and: 'the run names the task\'s tokens once: the sum of its two outcome lines'
        def summary = runSummaryOf('daemon-a')
        summary.get('counts').get('awaitingHuman').asInt() == 1
        summary.get('counts').get('delivered').asInt() == 1
        tokens(summary, 'pickupTokensByModel') == rounds(5)
        tokens(summary, 'pickupTokensByModel') == tokens(outcomes.last(), 'taskTokensByModel')
        assertSumOf(summary, outcomes)
        assertLedgerAddsUp(outcomes)
    }
}
