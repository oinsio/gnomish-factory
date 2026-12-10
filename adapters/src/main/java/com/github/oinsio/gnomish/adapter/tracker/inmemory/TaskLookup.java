package com.github.oinsio.gnomish.adapter.tracker.inmemory;

import com.github.oinsio.gnomish.app.port.tracker.TaskRef;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The one road {@link InMemoryTracker}'s port operations take to a single task entry of its task
 * map, counting each lookup: the in-memory form of "a read of one task" (a request for one issue or
 * its comments on GitHub), which the contract suite counts to show that listing the condition tasks
 * reads no task and that the held fact costs the ready listing no extra read (NFR-P1, FR9 of
 * add-subscription-limit-gate). A listing that walks the map names no single task and is no read.
 *
 * <p>Every method runs under the tracker's lock, which guards the map and the count alike; the
 * fixture seams of {@link InMemoryTrackerHarness} and {@link InMemoryTrackerSeeding} act as a human
 * or a fixture, not as the adapter, and reach the map directly.
 *
 * <p>Implements FR16, NFR-P1 of add-subscription-limit-gate.
 */
final class TaskLookup {

    private final Map<TaskRef, TrackedTask> store;
    private int reads;

    TaskLookup(Map<TaskRef, TrackedTask> store) {
        this.store = store;
    }

    /** The task {@code ref} names, or {@code null} when the map holds none; one read. */
    @Nullable
    TrackedTask find(TaskRef ref) {
        reads++;
        return store.get(ref);
    }

    /** The task {@code ref} names; one read. An unknown ref is a programming error of the caller. */
    TrackedTask require(TaskRef ref) {
        TrackedTask task = find(ref);
        if (task == null) {
            throw new NoSuchTrackedTaskException(ref);
        }
        return task;
    }

    /** The number of single-task reads made so far. */
    int reads() {
        return reads;
    }
}
