package com.github.oinsio.gnomish.domain.engine;

/**
 * Which event began a {@link StageVisit} (design D1, D10 of model-task-run-aggregate): the task
 * {@link #STARTED}, the previous stage passed and the task {@link #ADVANCED}, an approval opened a
 * gate ({@link #APPROVED}), a decision was recorded, by a human or by the arbiter ({@link
 * #DECIDED}), a resumed write returned the task with no reply ({@link #RESUMED}), or a transition
 * rule moved the task on a signal ({@link #SIGNALLED}, design D7 of add-signal-transitions; the
 * visit then carries its {@link EntryReason}).
 *
 * <p>Implements FR1 of model-task-run-aggregate; FR6 of add-signal-transitions.
 */
public enum VisitOpening {
    STARTED,
    ADVANCED,
    APPROVED,
    DECIDED,
    RESUMED,
    SIGNALLED
}
