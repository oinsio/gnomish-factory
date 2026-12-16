package com.github.oinsio.gnomish.adapter.tracker

import ch.qos.logback.classic.Level
import com.fasterxml.jackson.databind.JsonNode
import com.github.oinsio.gnomish.dashboard.LedgerAggregator
import com.github.oinsio.gnomish.dashboard.LedgerHistoryView
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate

/**
 * The world of {@link OperatorReportTruthSpec}: one task driven through a pass, failed attempts,
 * an escalation, a human's return, a delivery and the cleanup by one real {@code serve --drain}
 * run ({@link PickupLedgerWorld}, the human between the feed's polls by {@link
 * HumanBetweenPollsTracker}), so that both pickups write a summary and a ledger line into one serve
 * directory. The whole log, at the root logger, is captured while the run lasts, and the
 * expected figures of each pickup are read from the branch at the origin ({@link BranchRecord}),
 * never from a value the wiring built.
 *
 * <p>NFR-O1, M5 of fix-untruthful-operator-reports.
 */
trait OperatorReportTruthWorld implements PickupLedgerWorld {

    static final String INSTANCE = 'daemon-a'
    static final String ANCHOR = 'task lifecycle commit written for task PROJ-1: event='
    static final String ATTEMPT = /^attempt finished: stage=(\S+), attempt=(\d+), result=(\w+), position=(\S+), stageAttempts=(\d+)$/

    /** The ledger's {@code taskOutcome} lines of the run, oldest first; set by {@link #driveTheTask}. */
    List<JsonNode> ledger

    /**
     * Writes a pipeline of a passing stage, a stage that fails its check on both its attempts until
     * a file appears, and a passing stage; then runs one drain in which the first pickup escalates
     * the task, the human answers, returns it and lands the file, and the second pickup delivers it
     * and cleans the branch up. Every line the factory's loggers write meanwhile is captured.
     */
    void driveTheTask() {
        stages(build: passing(), test: failing(2), ship: passing())
        def humanTracker = new HumanBetweenPollsTracker(inMemory, {
            replyAndReturn()
            fixTheBuild()
        } as Runnable)
        trackerFactory = new FixedTrackerAdapterFactory({ humanTracker })
        // The whole log, at the root logger and at the level the operator's lines are written at,
        // for the run alone: a drain writes some fifty lines, serve's own loops a handful of them.
        logs = LogCaptureSupport.attach('ROOT', Level.INFO)
        ledger = drain(INSTANCE)
    }

    /** Every message the run logged, oldest first. */
    List<String> messages() {
        logs.list*.formattedMessage
    }

    /** The task branch as the origin holds it after the run. */
    BranchRecord branch() {
        def origin = tempDir.resolve('origin.git')
        BranchRecord.of({ String... args ->
            gitOutput(origin, args)
        }, 'PROJ-1')
    }

    /** The words of the lifecycle anchor lines, in the order they were logged. */
    List<String> anchorWords() {
        messages().findAll {
            it.startsWith(ANCHOR)
        }.collect {
            it.substring(ANCHOR.length())
        }
    }

    /** The attempt lines, each as [stage, attempt, result, position, stageAttempts], in the order they were logged. */
    List<List<String>> attemptLines() {
        messages().findAll {
            it.startsWith('attempt finished:')
        }.collect { String line ->
            def matcher = line =~ ATTEMPT
            assert matcher.matches(): "not an attempt line: $line"
            (1..5).collect {
                matcher.group(it)
            }
        }
    }

    /** What each round commit records of its round, in the attempt line's form. */
    List<List<String>> recordedRounds() {
        def record = branch()
        record.rounds().collect { commit ->
            def state = record.stateAt(commit)
            def round = state.attempts().last()
            assert commit.subject == "gnomish: round ${round.stage()}#${round.round()}"
            [
                round.stage(),
                "${round.round()}",
                round.result().wire(),
                BranchRecord.positionWord(state.position()),
                "${state.attemptsUsed()}"
            ]
        }
    }

    /**
     * The facts of each pickup as the branch records them, from the state of the commit that closed
     * its run: the stage, the stage's attempts, the task's rounds and tokens, and the pickup's own —
     * the task's at its close less the task's at the close of the pickup before it.
     */
    List<Map> recordedPickups() {
        def record = branch()
        UsageSnapshot before = UsageSnapshot.EMPTY
        record.terminals().collect { commit ->
            def state = record.stateAt(commit)
            def task = PickupSummaryLines.tokensOf(state.totals())
            def facts = [
                stage: BranchRecord.positionWord(state.position()),
                stageAttempts: state.attemptsUsed(),
                pickupRounds: state.totals().rounds() - before.rounds(),
                pickupTokens: less(task, PickupSummaryLines.tokensOf(before)),
                taskRounds: state.totals().rounds(),
                taskTokens: task,
            ]
            before = state.totals()
            facts
        }
    }

    /** The dashboard's history of the run's serve directory, on the day its ledger file names. */
    LedgerHistoryView dashboardHistory() {
        Path file = Files.walk(tempDir.resolve('home')).withCloseable { paths ->
            paths.filter { Path it ->
                it.parent?.fileName?.toString() == INSTANCE && it.fileName.toString() ==~ /ledger-.*\.jsonl/
            }.toList()
        }.with {
            assert it.size() == 1: "one ledger file expected: $it"
            it[0]
        }
        def day = LocalDate.parse(file.fileName.toString() - 'ledger-' - '.jsonl')
        new LedgerAggregator().aggregate(file.parent, day)
    }

    private static Map<String, List<Long>> less(Map<String, List<Long>> after, Map<String, List<Long>> before) {
        after.collectEntries { String model, List<Long> counts ->
            def held = before.get(model, [0L, 0L, 0L, 0L])
            [
                model,
                [counts, held].transpose().collect {
                    it[0] - it[1]
                }
            ]
        }.findAll { String model, List<Long> counts ->
            counts.any { it != 0L }
        }
    }
}
