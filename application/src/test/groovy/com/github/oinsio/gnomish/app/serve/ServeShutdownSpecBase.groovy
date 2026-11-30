package com.github.oinsio.gnomish.app.serve

import ch.qos.logback.classic.Logger as LogbackLogger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.github.oinsio.gnomish.app.ClaimTenure
import com.github.oinsio.gnomish.app.lease.ClaimBeat
import com.github.oinsio.gnomish.app.lease.ClaimLossFlag
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import java.nio.file.Path
import org.slf4j.LoggerFactory
import spock.lang.Specification
import spock.lang.TempDir

/**
 * Shared fixtures for the {@link ServeShutdown} specs — the SIGTERM sequence (FR11, design D9, M3):
 * interrupt the feed thread, flag every occupied slot's claim as gracefully stopping in the SAME
 * {@link com.github.oinsio.gnomish.app.lease.ClaimLossFlag} the round-boundary check already
 * consults, wait up to the grace window, then always kill the process tree. The process-tree step is
 * seamed behind {@link ProcessTreeKiller} so sequencing is provable without spawning or killing real
 * OS processes (the fake {@link RecordingKiller} stands in; {@link RealProcessTreeKiller}, the
 * production shutdown step, is driven on real processes by {@link ShutdownSweepSpec}).
 *
 * <p>The scenarios are split across sibling files to stay within the 200-line file cap:
 * {@link ServeShutdownSpec} (the sequence steps), {@link ServeShutdownDrainLoggingSpec} (the
 * grace-window summary line), and {@link ServeShutdownDrainRaceSpec} (concurrent drain races driven
 * by real threads), and {@link ServeShutdownDaemonLoopsSpec} (the daemon loops stop before the grace wait), and {@link ServeShutdownUnbeatenSlotSpec} (a slot claimed but not yet beating). This base holds only what more than one of them needs.
 *
 * Implements FR11, D9, M3 of add-factory-serve; fix-reaper-idle-liveness FR4.
 */
abstract class ServeShutdownSpecBase extends Specification {

    protected static final TaskRef A = new TaskRef('github:o/r#1')
    protected static final TaskRef B = new TaskRef('github:o/r#2')

    /** The epoch every held claim of these specs was registered for beating under (design D16). */
    protected static final ClaimEpoch EPOCH = new ClaimEpoch(1)

    /** A tenure book holding nothing: the shutdown reads the beat's captured epochs alone. */
    protected static final ClaimEpochSource NO_BOOK = ClaimEpochSource.NONE

    /**
     * The heartbeat's tenure as the shutdown sees it: {@code flag}, and a beat holding every ref
     * under {@code epoch} — what the beat captured when each slot's claim was registered.
     */
    protected static ClaimTenure tenureOf(ClaimLossFlag flag, ClaimEpoch epoch = EPOCH) {
        tenureOf(flag, Optional.of(epoch))
    }

    /** As above, with {@code captured} the beat's answer for every ref — empty for no registration. */
    protected static ClaimTenure tenureOf(ClaimLossFlag flag, Optional<ClaimEpoch> captured) {
        new ClaimTenure(new ClaimBeat() {
                    @Override
                    void register(TaskRef ref, ClaimEpoch registered) {}

                    @Override
                    void unregister(TaskRef ref) {}

                    @Override
                    Optional<ClaimEpoch> epochOf(TaskRef ref) {
                        captured
                    }
                }, flag)
    }

    @TempDir
    Path loopsRoot

    // Most scenarios are about shutdown()'s interrupt/flag/drain/kill sequence, not about the
    // daemon loops (design D9 of supervise-daemon-loops-and-embed-dashboard, covered by
    // ServeShutdownDaemonLoopsSpec) — inert, never-started loops are harmless collaborators for them.
    protected DaemonLoops inertLoops() {
        DaemonLoopsFixture.inert(loopsRoot)
    }

    // Captures ServeShutdown's log output so the grace-window summary line — the only observable
    // effect of awaitDrainedQuietly's boolean result and of the "any slot occupied" branch guarding
    // it — can be asserted on directly, the same pattern ReaperSpec uses.
    protected static List<ILoggingEvent> capture(Closure<Void> emit) {
        LogbackLogger logbackLogger = (LogbackLogger) LoggerFactory.getLogger(ServeShutdown)
        ListAppender<ILoggingEvent> appender = new ListAppender<>()
        appender.start()
        logbackLogger.addAppender(appender)
        try {
            emit()
        } finally {
            logbackLogger.detachAppender(appender)
            appender.stop()
        }
        return appender.list
    }
}
