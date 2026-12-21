package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent;
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome;

/**
 * Maps the recorded outcome an {@code End} command carries to the {@link TaskLifecycleEvent} its
 * commit is stamped with (design D17 of model-task-run-aggregate). {@link LifecycleWrite} is its
 * one caller, so the mapping is defined once for every {@code TaskRepository} realization in this
 * package.
 */
final class TaskOutcomeLifecycleEvent {

    private TaskOutcomeLifecycleEvent() {}

    static TaskLifecycleEvent of(RecordedOutcome outcome) {
        return switch (outcome) {
            case RecordedOutcome.Completed ignored -> TaskLifecycleEvent.COMPLETED;
            case RecordedOutcome.Paused ignored -> TaskLifecycleEvent.PAUSED;
            case RecordedOutcome.Escalated ignored -> TaskLifecycleEvent.ESCALATED;
            case RecordedOutcome.Aborted ignored -> TaskLifecycleEvent.ABORTED;
        };
    }
}
