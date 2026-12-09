package com.github.oinsio.gnomish.adapter.tracker.inmemory;

import com.github.oinsio.gnomish.app.port.tracker.ConditionReading;
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord;
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef;
import com.github.oinsio.gnomish.app.port.tracker.ConditionTask;
import com.github.oinsio.gnomish.app.port.tracker.ConditionText;
import com.github.oinsio.gnomish.app.port.tracker.StateLabels;

/**
 * One condition task as {@link InMemoryConditions} keeps it: the record and text the factory last
 * wrote, and the state labels the item wears — the same {@link StateLabels} a task's state stands
 * for, so a human can put any state on it, as on a tracker item (design D9 of
 * add-subscription-limit-gate). The needs-human label is the called-human fact, and the closed
 * flag ends its listing; no other label means anything to a condition task. Replaced whole on
 * every write, under the tracker's lock.
 *
 * <p>Implements FR10, FR11, FR15, FR16 of add-subscription-limit-gate.
 *
 * @param record the record as written; never null
 * @param text the title and text a human reads; never null
 * @param labels the state labels the item wears; never null
 */
record ConditionItem(ConditionRecord record, ConditionText text, StateLabels labels) {

    /** A new open condition task, wearing no state label. */
    static ConditionItem created(ConditionRecord record, ConditionText text) {
        return new ConditionItem(record, text, new StateLabels(false, false, false, false, false));
    }

    boolean open() {
        return !labels.closed();
    }

    /** The listing entry: the record as written and the needs-human label as the called-human fact. */
    ConditionTask listed(ConditionRef ref) {
        return new ConditionTask(ref, new ConditionReading.Written(record), labels.needsHuman());
    }

    /** The record and text rewritten; the labels, the called-human fact among them, kept. */
    ConditionItem rewritten(ConditionRecord newRecord, ConditionText newText) {
        return new ConditionItem(newRecord, newText, labels);
    }

    /** Closed, every other label kept. */
    ConditionItem closed() {
        return new ConditionItem(
                record,
                text,
                new StateLabels(labels.ready(), labels.working(), labels.needsHuman(), labels.delivered(), true));
    }

    /** Wearing the needs-human label: a called human. */
    ConditionItem calledHuman() {
        return new ConditionItem(
                record,
                text,
                new StateLabels(labels.ready(), labels.working(), true, labels.delivered(), labels.closed()));
    }

    /** Wearing the ready label a human put on it. */
    ConditionItem wearingReady() {
        return new ConditionItem(
                record,
                text,
                new StateLabels(true, labels.working(), labels.needsHuman(), labels.delivered(), labels.closed()));
    }
}
