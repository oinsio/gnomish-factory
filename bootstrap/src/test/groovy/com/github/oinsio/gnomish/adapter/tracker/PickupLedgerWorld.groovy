package com.github.oinsio.gnomish.adapter.tracker

import com.fasterxml.jackson.databind.JsonNode
import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.app.ServeObservabilityFixture
import com.github.oinsio.gnomish.app.TaskGitFixture
import com.github.oinsio.gnomish.app.port.git.TaskGit
import com.github.oinsio.gnomish.status.PickupHolder
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

/**
 * The world of {@link PickupUsageIdentitySpec} with each pickup a real {@code serve --drain} pass
 * instead of a {@code take}: every pickup is a fresh daemon process (its own instance, its own
 * pickup holder, its own serve directory), and its {@code taskOutcome} lines are read back from the
 * ledger files the real {@code LedgerJsonMapper} wrote. The figures come from the JSON fields, never
 * from a value the wiring built (FR5, FR6, FR16 of fix-untruthful-operator-reports).
 */
trait PickupLedgerWorld implements PickupUsageWorld, ServeObservabilityFixture {

    /**
     * No abort backoff: a daemon claims a task an earlier one aborted at its next feed pass, as {@code
     * take <ref>} does in the log half of the identity, instead of waiting out the window.
     */
    FactoryProperties.Tracker noBackoff() {
        new FactoryProperties.Tracker(Duration.ZERO, Duration.ZERO)
    }

    /**
     * The production backoff, for a drain whose pickup aborts: the task it aborted is not claimed
     * again within the same drain, so the drain is one pickup.
     */
    FactoryProperties.Tracker defaultBackoff() {
        new FactoryProperties.Tracker(null, null)
    }

    /** One drain by a freshly assembled daemon named {@code instanceName}; the ledger lines it wrote. */
    List<JsonNode> drain(String instanceName, FactoryProperties.Tracker backoff = noBackoff(), TaskGit git = TaskGitFixture.real()) {
        String fakeAgentBinary = FakeAgentSupport.propertiesFor('plain-round').agentCliBinary()
        def properties = testProperties(instanceName: instanceName, agentCliBinary: fakeAgentBinary, tracker: backoff)
        newDrainCommand(properties, newAssembly(properties), registeredClone, trackerFactory,
                new PickupHolder(), git).run(takeArgs('serve', "--dir=$projectDir", '--drain'))
        outcomeLines(instanceName)
    }

    /** Every line of {@code instanceName}'s ledger files, oldest first, as the real mapper wrote it. */
    List<JsonNode> ledgerLines(String instanceName) {
        List<Path> files = Files.walk(tempDir.resolve('home')).withCloseable { paths ->
            paths.filter { Path it ->
                it.parent?.fileName?.toString() == instanceName && it.fileName.toString() ==~ /ledger-.*\.jsonl/
            }.sorted().toList()
        }
        files.collectMany {
            readLedgerLines(it)
        }
    }

    /** The {@code taskOutcome} lines of {@code instanceName}'s ledger files, oldest first. */
    List<JsonNode> outcomeLines(String instanceName) {
        def lines = ledgerLines(instanceName).findAll {
            it.get('type').asText() == 'taskOutcome'
        }
        // FR6: a line as written carries neither retired field
        assert lines.every {
            !it.has('attemptsUsed') && !it.has('tokensByModel')
        }
        lines
    }

    /** A token map of a line ({@code pickupTokensByModel}, {@code taskTokensByModel}) in the summary line's form. */
    static Map<String, List<Long>> tokens(JsonNode line, String field) {
        line.get(field).properties().collectEntries { entry ->
            def usage = entry.value
            [
                entry.key,
                [
                    usage.get('input').asLong(),
                    usage.get('output').asLong(),
                    usage.get('cacheCreation').asLong(),
                    usage.get('cacheRead').asLong()
                ]
            ]
        }
    }

    /** The lines' pickups add up to the tip's totals, and the last line names those totals as the task's. */
    void assertLedgerAddsUp(List<JsonNode> lines) {
        def totals = tipTotals()
        assert lines.collect {
            it.get('pickupRounds').asInt()
        }.sum() == totals.rounds()
        assert PickupSummaryLines.sum(lines.collect {
            tokens(it, 'pickupTokensByModel')
        }) == PickupSummaryLines.tokensOf(totals)
        assert lines.last().get('taskRounds').asInt() == totals.rounds()
        assert tokens(lines.last(), 'taskTokensByModel') == PickupSummaryLines.tokensOf(totals)
    }
}
