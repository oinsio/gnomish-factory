package com.github.oinsio.gnomish.adapter.tracker

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTrackerHarness
import com.github.oinsio.gnomish.app.TaskGitFixture
import com.github.oinsio.gnomish.app.TwoInstanceTakeFixture
import com.github.oinsio.gnomish.app.port.git.UsageHistoryResult
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.time.Duration
import java.time.Instant

/**
 * The world of {@link PickupUsageIdentitySpec}: one task on an in-memory tracker and a real
 * repository, taken by fresh {@code take} pickups ({@link TwoInstanceTakeFixture}), whose summary
 * lines are captured from the log as they are written and compared with the totals the tip records.
 */
trait PickupUsageWorld implements TwoInstanceTakeFixture, PickupStages, KilledPickup {

    static final TaskRef REF = new TaskRef('PROJ-1')

    /** What one {@code plain-round} of the fake agent reports, in the line's order. */
    static final List<Long> ROUND = [120L, 45L, 10L, 5L]
    static final String MODEL = 'claude-fake-main-1'

    InMemoryTracker inMemory
    InMemoryTrackerHarness harness
    LogCaptureSupport logs
    final VirtualClock replyClock = new VirtualClock(Instant.parse('2026-01-01T00:00:00Z'))

    /** Seeds the one Ready task, writes the project, and starts capturing every logger's lines. */
    void seedReadyTask() {
        inMemory = new InMemoryTracker()
        harness = new InMemoryTrackerHarness(inMemory)
        harness.seed(REF, new TaskSnapshot('PROJ-1', UntrustedText.tracker('Add widgets'), UntrustedText.tracker('please add widgets')),
                new TrackerTaskState.Ready(), AbortFacts.none())
        tracker = inMemory
        trackerFactory = new FixedTrackerAdapterFactory({ inMemory })
        writeTwoInstanceProjectFixture()
        logs = LogCaptureSupport.attach('ROOT', Level.INFO)
    }

    /** One pickup by a freshly assembled instance; its exit code. */
    int take(String instanceName) {
        runExitCode(newCommand(instanceName), takeArgs('take', 'PROJ-1', "--dir=$projectDir"))
    }

    /** The summary lines the pickups logged so far, oldest first. */
    List<PickupSummaryLines.Line> summaries() {
        PickupSummaryLines.of(logs.list*.formattedMessage)
    }

    /**
     * The totals the task branch's tip records, as the usage walk reads them at the registered
     * commit ({@code TaskStoreGit.usageHistory}, what {@code gnomish usage} reads): of a delivered
     * task too, whose registered commit is the cleanup, read at the envelope it carries on from.
     */
    UsageSnapshot tipTotals() {
        (TaskGitFixture.realClaimless().store().usageHistory(projectDir, 'PROJ-1') as UsageHistoryResult.Found).recordedTotals()
    }

    /** The tokens of {@code count} fake-agent rounds, in the line's form. */
    static Map<String, List<Long>> rounds(int count) {
        [(MODEL): ROUND.collect { it * count }]
    }

    /** The human answers the parked task and returns it to Ready. */
    void replyAndReturn() {
        replyClock.advance(Duration.ofSeconds(1))
        harness.reply(REF, 'carry on', replyClock.instant())
        harness.returnToReady(REF)
    }

    /** Lands the file the failing stage's check asks for in the task's shared worktree. */
    void fixTheBuild() {
        Files.writeString(registeredClone.worktrees().resolve('PROJ-1').resolve('missing-file.txt'), 'now it exists\n')
    }

    /** The pickups' lines add up to the tip's totals, and the last line names those totals as the task's. */
    void assertAddUp(List<PickupSummaryLines.Line> lines) {
        def totals = tipTotals()
        assert lines*.pickupRounds.sum() == totals.rounds()
        assert PickupSummaryLines.sum(lines*.pickupTokens) == PickupSummaryLines.tokensOf(totals)
        assert lines.last().taskRounds == totals.rounds()
        assert lines.last().taskTokens == PickupSummaryLines.tokensOf(totals)
    }
}
