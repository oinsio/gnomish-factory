package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef
import com.github.oinsio.gnomish.app.port.tracker.ConditionTask
import com.github.oinsio.gnomish.app.port.tracker.ConditionText
import com.github.oinsio.gnomish.app.port.tracker.ConditionTracker
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import org.jspecify.annotations.Nullable

/**
 * The condition surface of an {@link InMemoryTracker}, handed on unchanged, with two seams of a
 * spec's own: every condition text written is kept ({@link #texts}), since a tracker keeps the text
 * where only a human reads it; and an operation can be made to throw ({@link #failOn}) — a
 * {@code RuntimeException} for a tracker that refuses, an {@code Error} for an instance killed at that
 * step, which no catch of the recorder stops.
 */
class ConditionTrackerTap implements ConditionTracker {

    final InMemoryTracker delegate
    final List<ConditionText> texts = []
    final List<String> notes = []
    private final Map<String, Throwable> failures = [:]

    ConditionTrackerTap(InMemoryTracker delegate) {
        this.delegate = delegate
    }

    /** From now on, {@code operation} throws {@code failure} before it reaches the tracker. */
    void failOn(String operation, Throwable failure) {
        failures[operation] = failure
    }

    private void step(String operation) {
        Throwable failure = failures[operation]
        if (failure != null) {
            throw failure
        }
    }

    @Override
    List<ConditionTask> listConditions() {
        step('listConditions')
        delegate.listConditions()
    }

    @Override
    ConditionRef recordCondition(@Nullable ConditionRef open, ConditionRecord record, ConditionText text) {
        step('recordCondition')
        texts << text
        delegate.recordCondition(open, record, text)
    }

    @Override
    void closeCondition(ConditionRef ref) {
        step('closeCondition')
        delegate.closeCondition(ref)
    }

    @Override
    void callHumanOnCondition(ConditionRef ref) {
        step('callHumanOnCondition')
        delegate.callHumanOnCondition(ref)
    }

    @Override
    void markHeld(TaskRef ref, ConditionIdentity condition, String note) {
        step('markHeld')
        notes << note
        delegate.markHeld(ref, condition, note)
    }
}
