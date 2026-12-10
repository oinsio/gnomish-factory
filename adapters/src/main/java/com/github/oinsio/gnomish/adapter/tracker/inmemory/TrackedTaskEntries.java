package com.github.oinsio.gnomish.adapter.tracker.inmemory;

import com.github.oinsio.gnomish.app.port.tracker.AbortFacts;
import com.github.oinsio.gnomish.app.port.tracker.ReadyTask;
import com.github.oinsio.gnomish.app.port.tracker.TaskRef;
import com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot;
import com.github.oinsio.gnomish.app.port.tracker.TrackerTask;
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import org.jspecify.annotations.Nullable;

/**
 * Assembles the entries {@link InMemoryTracker}'s task readings report — the {@code fetchTask} fact
 * set and the {@code listReady} entry — from a stored task's record and the facts {@link
 * TrackedTaskFacts} derives from its thread. A reference the task map does not hold, a condition
 * task's among them (FR15 of add-subscription-limit-gate: condition tasks live in their own
 * collection), is {@code Gone}.
 *
 * <p>Implements FR1 of fix-terminal-receipt-convergence; FR9, FR15, FR16 of add-subscription-limit-gate.
 */
final class TrackedTaskEntries {

    private TrackedTaskEntries() {}

    /**
     * The {@code fetchTask} fact set: a stored task's record plus {@code finished} and the tenure
     * boundary from its thread (FR1 of fix-terminal-receipt-convergence); an unknown ref is {@code Gone}.
     */
    static TrackerTask fetched(TaskRef ref, @Nullable TrackedTask task) {
        if (task == null) {
            var gone = new TaskSnapshot(ref.id(), UntrustedText.factory(ref.id()), UntrustedText.factory(""));
            return new TrackerTask(ref, gone, new TrackerTaskState.Gone(), AbortFacts.none(), false);
        }
        return new TrackerTask(
                ref,
                task.snapshot(),
                task.state(),
                task.abortFacts(),
                TrackedTaskFacts.finished(task),
                task.designators(),
                TrackedTaskFacts.tenureBoundary(task));
    }

    /** The {@code listReady} entry of a stored task, its held fact derived from the same thread (FR9). */
    static ReadyTask ready(TaskRef ref, TrackedTask task) {
        return new ReadyTask(
                ref,
                task.abortFacts(),
                TrackedTaskFacts.returned(task),
                TrackedTaskFacts.finished(task),
                task.snapshot().title(),
                TrackedTaskFacts.claim(task),
                TrackedTaskFacts.heldBy(task));
    }
}
