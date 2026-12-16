package com.github.oinsio.gnomish.adapter.tracker

import com.fasterxml.jackson.databind.JsonNode
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

/**
 * The truth spec of fix-untruthful-operator-reports (NFR-O1, M5): one task, on a bare origin and the
 * real adapters, driven by one real {@code serve --drain} run through a pass, two failed attempts,
 * an escalation, a human's return, a delivery and the cleanup ({@link OperatorReportTruthWorld}).
 * Every line an operator reads about it is compared with what the task branch records ({@link
 * BranchRecord}): each lifecycle anchor's word with the subject of the commit at that point of the
 * branch (FR1, FR2), each attempt line with the round its commit records (FR3), both summaries and
 * both {@code taskOutcome} ledger lines with the stage, the attempts and the usage the commit that
 * closed each pickup records (FR4, FR5, FR6), the dashboard's aggregate of the two lines with the
 * tip's totals (FR7, NFR-O2), and the whole captured log with the record notation of the usage types
 * (FR13, design D9 as amended again: the gate of that class on the real flow).
 *
 * <p>Reverting any one of FR1, FR3, FR4 and FR5 turns this spec red (M5).
 */
@Timeout(300)
class OperatorReportTruthSpec extends Specification implements OperatorReportTruthWorld {

    @TempDir
    Path tempDir

    def setup() {
        seedReadyTask()
        // The seeding attached the root logger; the drive attaches its own capture for the run alone.
        logs.detach()
    }

    def cleanup() {
        logs.detach()
    }

    // NFR-O1, M5: every line an operator reads about the task names what its branch records.
    def "NFR-O1: a task escalated, returned, delivered and cleaned up: every anchor, attempt, summary and ledger line is the branch's"() {
        when: 'one drain escalates the task, the human answers and returns it, and the next pickup delivers it'
        driveTheTask()
        def record = branch()

        then: 'FR1, FR2: each anchor names, in order, the word of the lifecycle commit at that point of the branch'
        def lifecycle = record.lifecycle()
        anchorWords() == lifecycle*.word()
        lifecycle*.subject == [
            'gnomish: task started',
            'gnomish: task escalated',
            'gnomish: task write-confirmed',
            'gnomish: task resumed',
            'gnomish: task completed',
            'gnomish: cleanup'
        ]

        and: 'FR3: each attempt line names the round its commit records, the position after it and the stage\'s attempts'
        def rounds = recordedRounds()
        rounds.size() == 5
        attemptLines() == rounds
        rounds*.getAt(2) == [
            'passed',
            'qualityFailure',
            'qualityFailure',
            'passed',
            'passed'
        ]

        and: 'the two pickups are the escalation and the delivery, and the last one closed on the tip\'s totals'
        def pickups = recordedPickups()
        pickups*.stage == ['test', 'pipelineEnd']
        pickups*.stageAttempts == [2, 0]
        pickups*.pickupRounds == [3, 2]
        pickups.last().taskRounds == tipTotals().rounds()
        pickups.last().taskTokens == PickupSummaryLines.tokensOf(tipTotals())

        and: 'FR4, FR5: both summaries name the stage, its attempts, the pickup and the task as the branch records them'
        def summaries = summaries()
        summaries*.outcome == ['awaitingHuman', 'delivered']
        summaries.collect {
            [stage: it.stage, stageAttempts: it.stageAttempts, pickupRounds: it.pickupRounds, pickupTokens: it.pickupTokens,
                taskRounds: it.taskRounds, taskTokens: it.taskTokens]
        } == pickups

        and: 'FR5, FR6: both ledger lines name the same facts, and their pickups add up to the tip'
        ledger*.get('outcome')*.asText() == ['awaitingHuman', 'delivered']
        ledger.collect {
            ledgerFacts(it)
        } == pickups
        assertLedgerAddsUp(ledger)

        and: 'FR7, NFR-O2: the dashboard\'s aggregate of the two lines is the tip\'s totals'
        def history = dashboardHistory()
        history.olderFormatLines() == 0
        history.tokensByModel().collectEntries { model, usage ->
            [
                model,
                [
                    usage.input(),
                    usage.output(),
                    usage.cacheCreation(),
                    usage.cacheRead()
                ]
            ]
        } == PickupSummaryLines.tokensOf(tipTotals())

        and: 'FR13, D9: no line of the whole captured log prints a usage value in its record notation'
        messages().size() > 0
        messages().findAll {
            it.contains('TokenUsage[') || it.contains('ModelUsage[') || it.contains('UsageSnapshot[')
        } == []
    }

    /** A ledger line's facts in the form of {@link OperatorReportTruthWorld#recordedPickups}; a line past the pipeline's end names no stage. */
    private static Map ledgerFacts(JsonNode line) {
        [
            stage: line.get('stage').isNull() ? 'pipelineEnd' : line.get('stage').asText(),
            stageAttempts: line.get('stageAttempts').asInt(),
            pickupRounds: line.get('pickupRounds').asInt(),
            pickupTokens: tokens(line, 'pickupTokensByModel'),
            taskRounds: line.get('taskRounds').asInt(),
            taskTokens: tokens(line, 'taskTokensByModel'),
        ]
    }
}
