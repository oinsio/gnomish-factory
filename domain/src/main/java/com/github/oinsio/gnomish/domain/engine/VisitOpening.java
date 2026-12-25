package com.github.oinsio.gnomish.domain.engine;

/**
 * Which event began a {@link StageVisit} (design D1, D10 of model-task-run-aggregate): the task
 * {@link #STARTED}, the previous stage passed and the task {@link #ADVANCED}, an approval opened a
 * gate ({@link #APPROVED}), a decision was recorded, by a human or by the arbiter ({@link
 * #DECIDED}), or a resumed write returned the task with no reply ({@link #RESUMED}).
 *
 * <p>Implements FR1 of model-task-run-aggregate.
 */
public enum VisitOpening {
    STARTED,
    ADVANCED,
    APPROVED,
    DECIDED,
    RESUMED
}
