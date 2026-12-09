package com.github.oinsio.gnomish.adapter.tracker.inmemory;

import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord;
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef;
import com.github.oinsio.gnomish.app.port.tracker.ConditionTask;
import com.github.oinsio.gnomish.app.port.tracker.ConditionText;
import com.github.oinsio.gnomish.app.port.tracker.StateLabels;
import com.github.oinsio.gnomish.app.port.tracker.TaskRef;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;

/**
 * The condition tasks of {@link InMemoryTracker}: their own collection, never in the task map, so
 * no task reading can meet one (FR15 of add-subscription-limit-gate) and listing them reads no task
 * (NFR-P1). Items are kept in creation order and never removed: a closed one stays, unlisted, as a
 * closed tracker item does. Every operation runs under the tracker's lock and does no blocking
 * work there.
 *
 * <p>References share one namespace with the tasks', as a tracker's item numbers do: a minted id
 * skips any id the task map already holds, so a condition task's reference spelled as a {@link
 * TaskRef} names no task and every task reading reports it {@code Gone}.
 *
 * <p>The port folds and judges nothing (design D10): two records of one key are two items, an
 * update replaces the record of the open item it names, a close is idempotent.
 *
 * <p>Implements FR10, FR11, FR15, FR16, NFR-P1 of add-subscription-limit-gate.
 */
final class InMemoryConditions {

    private final InMemoryTracker tracker;
    /** Every condition task ever created, in creation order; guarded by the tracker's lock. */
    private final Map<ConditionRef, ConditionItem> items = new LinkedHashMap<>();
    /** The last number minted into a condition task's id; guarded by the tracker's lock. */
    private int minted;

    InMemoryConditions(InMemoryTracker tracker) {
        this.tracker = tracker;
    }

    /** The open condition tasks with their records as written; the task map is not touched. */
    List<ConditionTask> list() {
        return tracker.withLock(() -> items.entrySet().stream()
                .filter(entry -> entry.getValue().open())
                .map(entry -> entry.getValue().listed(entry.getKey()))
                .toList());
    }

    /**
     * Replaces the record and text of {@code open} when it names an open item, keeping its labels;
     * otherwise — no item named, or the one named is closed or unknown — creates a new item: a
     * closed condition task is never reopened, and the hold the caller met is still recorded.
     */
    ConditionRef record(@Nullable ConditionRef open, ConditionRecord record, ConditionText text) {
        return tracker.withLock(() -> {
            if (open != null) {
                ConditionItem current = items.get(open);
                if (current != null && current.open()) {
                    items.put(open, current.rewritten(record, text));
                    return open;
                }
            }
            ConditionRef created = mint();
            items.put(created, ConditionItem.created(record, text));
            return created;
        });
    }

    /** Closes the item; closing a closed one changes nothing. */
    void close(ConditionRef ref) {
        relabel(ref, ConditionItem::closed);
    }

    /** Puts the needs-human label on the item; a closed item stays closed. */
    void callHuman(ConditionRef ref) {
        relabel(ref, ConditionItem::calledHuman);
    }

    /** The state labels the item wears, closed or not; for {@link InMemoryConditionHarness}. */
    StateLabels labels(ConditionRef ref) {
        return tracker.withLock(() -> require(ref).labels());
    }

    /**
     * Replaces the item {@code ref} names with {@code change} of it: the one label edit the port
     * writes and {@link InMemoryConditionHarness}'s human acts share. An unknown reference is a
     * programming error of the caller: no tracker item carries it.
     */
    void relabel(ConditionRef ref, UnaryOperator<ConditionItem> change) {
        tracker.withLock(() -> {
            items.put(ref, change.apply(require(ref)));
        });
    }

    /** The item {@code ref} names; an unknown reference is refused, under the tracker's lock. */
    private ConditionItem require(ConditionRef ref) {
        ConditionItem item = items.get(ref);
        if (item == null) {
            throw new IllegalArgumentException("no in-memory condition task " + ref.id());
        }
        return item;
    }

    /**
     * The next id no task and no condition task holds; under the tracker's lock. Recurses past each
     * id the task map already holds: at most once per task seeded under a condition-shaped id.
     */
    private ConditionRef mint() {
        minted++;
        String id = "condition-" + minted;
        if (tracker.store.containsKey(new TaskRef(id))) {
            return mint();
        }
        return new ConditionRef(id);
    }
}
