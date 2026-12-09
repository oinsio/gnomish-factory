package com.github.oinsio.gnomish.adapter.tracker.inmemory;

import com.github.oinsio.gnomish.app.port.tracker.AbortRecord;
import com.github.oinsio.gnomish.app.port.tracker.ClaimResult;
import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity;
import com.github.oinsio.gnomish.app.port.tracker.ParkReason;
import com.github.oinsio.gnomish.app.port.tracker.TaskRef;
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState;

/**
 * The coordination writes of {@link InMemoryTracker} — {@code claim}, {@code release}, {@code park}, {@code
 * finish}, {@code declineFinished}, {@code recordAbort}, {@code recordProgress}, {@code
 * acknowledgeDecision}, {@code postNote}, {@code markHeld} — extracted from that class for file size. Each runs
 * under the tracker's coarse lock via
 * {@link InMemoryTracker#withLock(java.util.function.Supplier)} and appends a {@link
 * CorrespondenceEntry} to the task's thread, except {@code release} (FR18, M3, UX4, D2 of
 * add-tracker-port). State, claim, and thread mutation stay on {@link TrackedTask}.
 */
record InMemoryWriteOps(InMemoryTracker tracker) {

    /**
     * Claims {@code ref} for {@code instanceId} unless another holder works it: check, decide and
     * mutate under the one lock, so a race has exactly one winner (NFR-R1). The tracker's {@code
     * claimGate}, when armed, runs first and outside the lock, to interleave a race (FR3).
     */
    ClaimResult claim(TaskRef ref, String instanceId) {
        Runnable gate = tracker.claimGate;
        if (gate != null) {
            gate.run();
        }
        return tracker.withLock(() -> {
            TrackedTask task = tracker.lookup.require(ref);
            if (task.state() instanceof TrackerTaskState.Working(String holder)) {
                return new ClaimResult.Held(holder);
            }
            task.state(new TrackerTaskState.Working(instanceId));
            ClaimMarker marker = tracker.claimClock.mint(instanceId);
            task.establishClaim(marker);
            task.note(CorrespondenceEntry.Kind.CLAIM, "claimed by " + instanceId);
            return new ClaimResult.Acquired(marker.epoch());
        });
    }

    /** Leaves the logical state untouched (design D2, FR15) but drops any claim marker (FR5). */
    void release(TaskRef ref) {
        runLocked(() -> tracker.lookup.require(ref).clearClaim());
    }

    void park(TaskRef ref, ParkReason reason, String report) {
        runLocked(() -> {
            TrackedTask task = tracker.lookup.require(ref);
            task.state(new TrackerTaskState.AwaitingHuman(reason));
            task.clearClaim();
            task.parkReason(reason);
            task.report(report);
            task.note(CorrespondenceEntry.Kind.PARK, "parked (" + reason + "): " + report);
        });
    }

    void finish(TaskRef ref, String summary) {
        runLocked(() -> {
            TrackedTask task = tracker.lookup.require(ref);
            task.state(new TrackerTaskState.Finished());
            task.clearClaim();
            task.summary(summary);
            task.note(CorrespondenceEntry.Kind.FINISH, summary);
        });
    }

    /**
     * Restores terminal status on a reopened-finished task, then posts {@code message} as a
     * {@code NOTE} — never {@code PARK}/{@code FINISH} — so it carries no weight in the {@code
     * returned}/{@code finished} derivations (design D3). D5: status is restored first, and the
     * note posted only when the transition actually happened; an already-{@code Finished} task is
     * a complete no-op (FR4, UX2 of enforce-finish-terminality).
     */
    void declineFinished(TaskRef ref, String message) {
        runLocked(() -> {
            TrackedTask task = tracker.lookup.require(ref);
            if (task.state() instanceof TrackerTaskState.Finished) {
                return;
            }
            task.state(new TrackerTaskState.Finished());
            task.note(CorrespondenceEntry.Kind.NOTE, message);
        });
    }

    void recordAbort(TaskRef ref, AbortRecord record) {
        runLocked(() -> {
            TrackedTask task = tracker.lookup.require(ref);
            task.recordAbort(record.at(), record.category());
            task.state(new TrackerTaskState.Ready());
            task.clearClaim();
            task.note(
                    CorrespondenceEntry.Kind.ABORT,
                    "abort (" + record.category().wireValue() + "): " + record.cause());
        });
    }

    /** Resets abort history only; leaves the logical state untouched (D1-D4, FR3/UX1 of fix-abort-progress-reset). */
    void recordProgress(TaskRef ref) {
        runLocked(() -> {
            TrackedTask task = tracker.lookup.require(ref);
            task.recordProgress();
            task.note(CorrespondenceEntry.Kind.PROGRESS, "progress recorded");
        });
    }

    void acknowledgeDecision(TaskRef ref, String decisionText) {
        runLocked(() -> {
            TrackedTask task = tracker.lookup.require(ref);
            task.acknowledge();
            task.note(CorrespondenceEntry.Kind.ACK, "acting on decision: " + decisionText);
        });
    }

    /**
     * The held marker (FR9 of add-subscription-limit-gate): one {@code HELD} entry naming {@code
     * condition}, with {@code note} as its text. A note, never a transition: state, claim and abort
     * facts are untouched; the ready listing derives the held fact from the entry until a claim
     * follows it. One marker per claim tenure (NFR-R1): a marker the live claim already wrote is
     * rewritten in place, as GitHub updates its tenure-scoped comment, rather than joined by another.
     */
    void markHeld(TaskRef ref, ConditionIdentity condition, String note) {
        runLocked(() -> {
            TrackedTask task = tracker.lookup.require(ref);
            CorrespondenceEntry marker = CorrespondenceEntry.held(condition, note);
            int earlier = TrackedTaskFacts.heldOfLiveClaim(task);
            if (earlier < 0) {
                task.note(marker);
            } else {
                task.rewrite(earlier, marker);
            }
        });
    }

    /** No read-side fact, but still belongs in the thread (UX4). */
    void postNote(TaskRef ref, String text) {
        runLocked(() -> tracker.lookup.require(ref).note(CorrespondenceEntry.Kind.NOTE, text));
    }

    private void runLocked(Runnable body) {
        tracker.withLock(body);
    }
}
