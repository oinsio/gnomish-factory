package com.github.oinsio.gnomish.adapter.tracker.inmemory;

import com.github.oinsio.gnomish.app.port.tracker.AbortRecord;
import com.github.oinsio.gnomish.app.port.tracker.ClaimFacts;
import com.github.oinsio.gnomish.app.port.tracker.ClaimResult;
import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity;
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord;
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef;
import com.github.oinsio.gnomish.app.port.tracker.ConditionTask;
import com.github.oinsio.gnomish.app.port.tracker.ConditionText;
import com.github.oinsio.gnomish.app.port.tracker.HeartbeatResult;
import com.github.oinsio.gnomish.app.port.tracker.HumanReply;
import com.github.oinsio.gnomish.app.port.tracker.OpenTask;
import com.github.oinsio.gnomish.app.port.tracker.ParkReason;
import com.github.oinsio.gnomish.app.port.tracker.ReadyTask;
import com.github.oinsio.gnomish.app.port.tracker.RemoveStaleClaimResult;
import com.github.oinsio.gnomish.app.port.tracker.RepairIndexResult;
import com.github.oinsio.gnomish.app.port.tracker.TaskRef;
import com.github.oinsio.gnomish.app.port.tracker.Tracker;
import com.github.oinsio.gnomish.app.port.tracker.TrackerFacts;
import com.github.oinsio.gnomish.app.port.tracker.TrackerTask;
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * In-memory reference implementation of the {@link Tracker} port (design D15): the executable example
 * for adapter authors (FR3, G2). Tasks live in one insertion-ordered {@link LinkedHashMap} (queue
 * order for {@link #listReady(int)}); every operation runs under one coarse {@link ReentrantLock} via
 * {@link #withLock}, since {@link #claim(TaskRef, String)}'s check/decide/mutate must be observably
 * atomic (NFR-R1). {@link InMemoryTrackerHarness} adds simulation/seeding hooks over the
 * package-private {@link #store}/{@link #lock}. Every coordination write appends a {@link
 * CorrespondenceEntry} to the task's thread except {@code release} (FR18, M3, UX4, D2). Condition
 * tasks live in {@link InMemoryConditions}, never in the task map. Implements FR1, FR2, FR3, FR18,
 * M3, UX4 of add-tracker-port; FR15, FR16 of add-subscription-limit-gate.
 */
public class InMemoryTracker implements Tracker {

    /** The task store, in insertion (adapter queue) order; guarded by {@link #lock}. */
    final Map<TaskRef, TrackedTask> store = new LinkedHashMap<>();
    /** Guards every read/write of {@link #store} and each {@link TrackedTask}'s mutable fields. */
    final ReentrantLock lock = new ReentrantLock();
    /** The port operations' one road to a single task entry, counting each read (NFR-P1 of add-subscription-limit-gate). */
    final TaskLookup lookup = new TaskLookup(store);
    /** The condition tasks: their own collection, never in {@link #store} (FR15, FR16 of add-subscription-limit-gate). */
    final InMemoryConditions conditions = new InMemoryConditions(this);
    /** Per-adapter monotonic minter for claim markers and their advancing versions (FR5). */
    final ClaimClock claimClock = new ClaimClock();
    /** Lease-maintenance trio (listOpen/heartbeat/removeStaleClaim), split out for file size. */
    final InMemoryLeaseOps leaseOps = new InMemoryLeaseOps(this);
    /** Coordination writes (release/park/finish/recordAbort/recordProgress/ack/note), split out for file size. */
    final InMemoryWriteOps writeOps = new InMemoryWriteOps(this);
    /** Race-interleaving hook (FR3): run by {@code claim} before the lock (see harness {@code armClaimGate}). */
    @Nullable
    Runnable claimGate;

    @Override
    public List<ReadyTask> listReady(int limit) {
        if (limit <= 0) {
            throw new IllegalArgumentException("listReady limit must be positive, was " + limit);
        }
        return withLock(() -> store.entrySet().stream()
                .filter(entry -> entry.getValue().state() instanceof TrackerTaskState.Ready)
                .limit(limit)
                .map(entry -> TrackedTaskEntries.ready(entry.getKey(), entry.getValue()))
                .toList());
    }

    @Override
    public TrackerTask fetchTask(TaskRef ref) {
        return withLock(() -> TrackedTaskEntries.fetched(ref, lookup.find(ref)));
    }

    @Override
    public List<HumanReply> collectDecisions(TaskRef ref) {
        return withLock(() -> lookup.require(ref).decisionsSinceAck());
    }

    @Override
    public ClaimResult claim(TaskRef ref, String instanceId) {
        return writeOps.claim(ref, instanceId);
    }

    @Override
    public void release(TaskRef ref) {
        writeOps.release(ref);
    }

    @Override
    public void park(TaskRef ref, ParkReason reason, String report) {
        writeOps.park(ref, reason, report);
    }

    @Override
    public void finish(TaskRef ref, String summary) {
        writeOps.finish(ref, summary);
    }

    @Override
    public void declineFinished(TaskRef ref, String message) {
        writeOps.declineFinished(ref, message);
    }

    @Override
    public void recordAbort(TaskRef ref, AbortRecord record) {
        writeOps.recordAbort(ref, record);
    }

    @Override
    public void recordProgress(TaskRef ref) {
        writeOps.recordProgress(ref);
    }

    @Override
    public void acknowledgeDecision(TaskRef ref, String decisionText) {
        writeOps.acknowledgeDecision(ref, decisionText);
    }

    @Override
    public void postNote(TaskRef ref, String text) {
        writeOps.postNote(ref, text);
    }

    @Override
    public List<OpenTask> listOpen() {
        return leaseOps.listOpen();
    }

    @Override
    public HeartbeatResult heartbeat(TaskRef ref, String progressPayload) {
        return leaseOps.heartbeat(ref, progressPayload);
    }

    @Override
    public RemoveStaleClaimResult removeStaleClaim(TaskRef ref, ClaimFacts observedClaim) {
        return leaseOps.removeStaleClaim(ref, observedClaim);
    }

    @Override
    public RepairIndexResult repairIndex(TaskRef ref, TrackerFacts observedFacts) {
        return leaseOps.repairIndex(ref, observedFacts);
    }

    @Override
    public List<ConditionTask> listConditions() {
        return conditions.list();
    }

    @Override
    public ConditionRef recordCondition(@Nullable ConditionRef open, ConditionRecord record, ConditionText text) {
        return conditions.record(open, record, text);
    }

    @Override
    public void closeCondition(ConditionRef ref) {
        conditions.close(ref);
    }

    @Override
    public void callHumanOnCondition(ConditionRef ref) {
        conditions.callHuman(ref);
    }

    @Override
    public void markHeld(TaskRef ref, ConditionIdentity condition, String note) {
        writeOps.markHeld(ref, condition, note);
    }

    <T> T withLock(Supplier<T> body) {
        lock.lock();
        try {
            return body.get();
        } finally {
            lock.unlock();
        }
    }

    /** Void variant of {@link #withLock(Supplier)} for mutations with no result to return. */
    void withLock(Runnable body) {
        lock.lock();
        try {
            body.run();
        } finally {
            lock.unlock();
        }
    }
}
