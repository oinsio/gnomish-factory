package com.github.oinsio.gnomish.app.sandboxlifecycle

import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.lease.Reaper
import com.github.oinsio.gnomish.app.lease.StalenessMemory
import com.github.oinsio.gnomish.app.lease.VirtualMonotonicTime
import com.github.oinsio.gnomish.app.port.tracker.OpenTask
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import java.time.Duration
import java.time.Instant
import spock.lang.Specification

/**
 * FR12, NFR-R3, M5, design D15 and D18 of harden-verification-integrity (task 3.2), on virtual time:
 * the race the remembered listing lost. The daemon's two loops run on their own cadences — the
 * sweep, which lists the objects and then derives their ownership, and the claim reaper, which lists
 * the tracker and times its shapes — and a task is claimed at every offset between two sweep
 * passes, in 250 ms steps across two sweep intervals: the tracker's working label, its claim marker,
 * the tenure book's epoch (the claim's answer) and the box's creation, each a quarter-second apart.
 * At no offset does any pass find the box unowned. The minimum age is zero, so ownership, not youth,
 * is what protects it, and the reaper's ticks — which once published the listing the sweep read —
 * are interleaved with every pass and change nothing.
 */
class SweepOwnershipRaceSpec extends Specification {

    static final Duration STEP = Duration.ofMillis(250)
    static final Duration SWEEP_INTERVAL = Duration.ofSeconds(60)
    static final Duration REAPER_INTERVAL = Duration.ofSeconds(45)
    static final String TASK = 't7'
    static final ClaimEpoch EPOCH = new ClaimEpoch(12)

    def "M5, D15: a task claimed at any offset between two passes of both loops keeps its box"() {
        expect:
        offsets().every { Duration offset ->
            def run = race(offset)
            assert run.verdicts.every {
                it == OwnershipVerdict.OWNED_BY_TENURE
            }: "offset $offset: ${run.verdicts}"
            assert !run.verdicts.isEmpty(): "offset $offset: no pass saw the box"
            assert run.reaperTicks> 0
            true
        }
    }

    private static List<Duration> offsets() {
        long steps = SWEEP_INTERVAL.multipliedBy(2).dividedBy(STEP)
        (0..<steps).collect { STEP.multipliedBy(it) }
    }

    /** One timeline, from the start to three sweep intervals past the claim: every step runs whichever loops are due. */
    private static Map race(Duration offset) {
        def clock = new VirtualClock(Instant.EPOCH)
        def book = new ClaimEpochBook()
        List<OpenTask> open = []
        Instant boxCreatedAt = null
        def tracker = [listOpen: {
                open
            }, listReady: { int limit ->
                []
            }] as Tracker
        def reaper = new Reaper(tracker, new StalenessMemory(new VirtualMonotonicTime(), Duration.ofMinutes(10)))
        def ownership = new BoxOwnership(book, {
            open
        } as OwnershipListing, {
            OwnershipFixture.THIS
        } as SweepInstance)
        List<OwnershipVerdict> verdicts = []
        int reaperTicks = 0
        Instant end = Instant.EPOCH + offset + SWEEP_INTERVAL.multipliedBy(3)
        while (clock.instant() <= end) {
            Duration since = Duration.between(Instant.EPOCH, clock.instant())
            if (since == offset) {
                open = [
                    OwnershipFixture.claimPending(TASK)
                ]
            }
            if (since == offset + STEP) {
                open = [
                    OwnershipFixture.claimed(TASK, EPOCH.token(), OwnershipFixture.THIS.value())
                ]
            }
            if (since == offset + STEP.multipliedBy(2)) {
                book.issued(TASK, EPOCH)
            }
            if (since == offset + STEP.multipliedBy(3)) {
                boxCreatedAt = clock.instant()
            }
            if (since.toMillis() % REAPER_INTERVAL.toMillis() == 0) {
                reaper.reapOnce(book.epochFor(TASK).isPresent() ? [new TaskRef(TASK)] : [])
                reaperTicks++
            }
            if (since.toMillis() % SWEEP_INTERVAL.toMillis() == 0) {
                // The pass lists the objects first, and only then reads the book and the tracker.
                boolean listed = boxCreatedAt != null
                def pass = ownership.afterListing(Duration.ZERO)
                if (listed) {
                    Duration age = Duration.between(boxCreatedAt, clock.instant())
                    verdicts << pass.judge(new StampedObject(TASK, false, OwnershipFixture.THIS.value(), EPOCH, age))
                }
            }
            clock.advance(STEP)
        }
        [verdicts: verdicts, reaperTicks: reaperTicks]
    }
}
