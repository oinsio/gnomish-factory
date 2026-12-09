package com.github.oinsio.gnomish.app.serve

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTrackerHarness
import com.github.oinsio.gnomish.app.FeedProviderConditions
import com.github.oinsio.gnomish.app.condition.ConditionFixtures
import com.github.oinsio.gnomish.app.condition.UnreadableConditionLog
import com.github.oinsio.gnomish.app.port.run.ProviderHoldLine
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef
import com.github.oinsio.gnomish.app.port.tracker.ConditionTask
import com.github.oinsio.gnomish.app.port.tracker.ConditionTracker
import com.github.oinsio.gnomish.app.port.tracker.InstanceId
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.engine.fake.BudgetedVirtualSleeper
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList
import spock.lang.Specification

/**
 * The feed of the provider-condition operator-line specs (NFR-O1, NFR-S1 of
 * add-subscription-limit-gate, design D11): the real feed automaton over one in-memory tracker, as
 * {@code FeedProviderHoldSpec} builds it, with the hold renderer in a zone of its own and the daemon's
 * provider-hold lines and unreadable-record lines captured. The listing shows the in-memory tracker's
 * condition tasks and any a feature adds to {@link #extra}, which is how an unreadable record is
 * listed.
 */
abstract class FeedConditionLinesSpecBase extends Specification {
    protected static final Duration IDLE = Duration.ofSeconds(30)
    protected static final ZoneId ZONE = ZoneId.of('Europe/Moscow')

    protected final VirtualClock clock = new VirtualClock(ConditionFixtures.NOW)
    protected final InMemoryTracker tracker = new InMemoryTracker()
    /** Condition tasks the listing shows beside the in-memory tracker's: an unreadable record. */
    protected final List<ConditionTask> extra = new CopyOnWriteArrayList<>()
    protected final ConditionTracker listing = [listConditions: {
            -> tracker.listConditions() + extra
        }] as ConditionTracker

    protected LogCaptureSupport holdLines
    protected LogCaptureSupport unreadableLines

    def setup() {
        holdLines = LogCaptureSupport.attach(ProviderHoldLog, Level.DEBUG)
        unreadableLines = LogCaptureSupport.attach(UnreadableConditionLog, Level.DEBUG)
    }

    def cleanup() {
        holdLines?.detach()
        unreadableLines?.detach()
    }

    protected FeedAutomaton feed() {
        new FeedAssembly(VirtualTimeEquipment.on(clock, new BudgetedVirtualSleeper(clock)),
                new IdleTiming(IDLE, Duration.ofMinutes(2), Duration.ofHours(1), new FixedRandom()), 100,
                new ProviderHoldLine(ZONE))
                .feedAutomaton(tracker, InstanceId.generate('gnome'), new SlotLedger(1, clock), { TaskRef ref -> } as SlotRunner,
                DirtyNotifier.NOOP, DaemonConditionFixtures.closedConditions(),
                FeedProviderConditions.over(listing, ConditionFixtures.law(), [claude: 'team-a'], clock))
    }

    protected void ready(int count) {
        def harness = new InMemoryTrackerHarness(tracker)
        (1..count).each {
            def ref = new TaskRef("PROJ-${it}")
            harness.seed(ref, new TaskSnapshot(ref.id(), UntrustedText.tracker('t'), UntrustedText.tracker('b')),
                    new TrackerTaskState.Ready(), AbortFacts.none())
        }
    }

    protected ConditionRef record(Map fields = [:]) {
        tracker.recordCondition(null, ConditionFixtures.record(fields), ConditionFixtures.TEXT)
    }

    protected List<String> lines(Level level) {
        holdLines.list.findAll { it.level == level }*.formattedMessage
    }
}
