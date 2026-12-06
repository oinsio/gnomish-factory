package com.github.oinsio.gnomish.app.sandboxlifecycle

import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.lease.EpochRecordingTracker
import com.github.oinsio.gnomish.app.port.tracker.ClaimFacts
import com.github.oinsio.gnomish.app.port.tracker.ClaimResult
import com.github.oinsio.gnomish.app.port.tracker.ClaimVersion
import com.github.oinsio.gnomish.app.port.tracker.InstanceId
import com.github.oinsio.gnomish.app.port.tracker.OpenTask
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.port.tracker.StateLabels
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerFacts
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant

/**
 * The sweep's ownership verdict for specs (design D15 of harden-verification-integrity): the
 * production {@link BoxOwnership} over a real {@link ClaimEpochBook} the fixture fills, a listing the
 * spec scripts, and one fixed instance — the one the sandbox fixtures stamp their objects with. The
 * verdict itself is never faked: a spec that needs "owned" holds a tenure, one that needs "unowned"
 * holds none.
 */
final class OwnershipFixture {

    /** The instance every fixture ownership is, and every fixture stamp names. */
    static final InstanceId THIS = new InstanceId('proj-test-instance', 'stamp1')

    /** Another instance, whose stamps this one never holds. */
    static final InstanceId OTHER = new InstanceId('proj-test-other', 'stamp2')

    private OwnershipFixture() {
    }

    /**
     * A tenure book holding {@code tenures} (task id → epoch token), filled the way production fills
     * it: through the claim writer ({@link EpochRecordingTracker}) over a tracker that issues each epoch.
     */
    static ClaimEpochBook book(Map<String, Long> tenures) {
        def book = new ClaimEpochBook()
        tenures.each { id, token ->
            def tracker = [claim: { TaskRef ref, String instance ->
                    new ClaimResult.Acquired(new ClaimEpoch(token))
                }] as Tracker
            new EpochRecordingTracker(tracker, book).claim(new TaskRef(id), THIS.value())
        }
        book
    }

    /** This instance holding {@code tenures}, its pass listing {@code open} when it must. */
    static BoxOwnership holding(Map<String, Long> tenures = [:], List<OpenTask> open = []) {
        new BoxOwnership(book(tenures), {
            open
        } as OwnershipListing, {
            THIS
        } as SweepInstance)
    }

    /** {@link #OTHER} instance, holding no tenure, its pass listing {@code open}: every fixture stamp is another's. */
    static BoxOwnership asOther(List<OpenTask> open) {
        new BoxOwnership(new ClaimEpochBook(), {
            open
        } as OwnershipListing, {
            OTHER
        } as SweepInstance)
    }

    /** This instance holding {@code tenures}, its tracker listing failing. */
    static BoxOwnership listingFails(Map<String, Long> tenures = [:]) {
        new BoxOwnership(book(tenures), {
            throw new IllegalStateException('tracker unreachable')
        } as OwnershipListing, { THIS } as SweepInstance)
    }

    /** A working task whose live claim was issued under {@code epoch}, held by {@code holder}. */
    static OpenTask claimed(String taskId, long epoch, String holder = OTHER.value()) {
        def version = new ClaimVersion('marker-' + taskId, Instant.EPOCH, new ClaimEpoch(epoch))
        new OpenTask(new TaskRef(taskId), new TrackerTaskState.Working(holder), version, UntrustedText.tracker(taskId),
                TrackerFacts.of(StateLabels.workingOnly(), new ClaimFacts.Live(holder, version)))
    }

    /** A task parked for a human. */
    static OpenTask awaitingHuman(String taskId) {
        new OpenTask(new TaskRef(taskId), new TrackerTaskState.AwaitingHuman(ParkReason.ESCALATION), null,
                UntrustedText.tracker(taskId), TrackerFacts.of(StateLabels.needsHumanOnly()))
    }

    /** A working task with no claim footprint: the claim sequence's kill window, which the reaper repairs. */
    static OpenTask claimPending(String taskId) {
        new OpenTask(new TaskRef(taskId), new TrackerTaskState.Working('someone'), null, UntrustedText.tracker(taskId),
                TrackerFacts.of(StateLabels.workingOnly()))
    }
}
