package com.github.oinsio.gnomish.domain.engine;

/**
 * Which event began a {@link StageVisit} (design D1, D10 of model-task-run-aggregate): the task
 * {@link #STARTED}, the previous stage passed and the task {@link #ADVANCED}, an approval opened a
 * gate ({@link #APPROVED}), a decision was recorded, by a human or by the arbiter ({@link
 * #DECIDED}), or a resumed write returned the task with no reply ({@link #RESUMED}).
 *
 * <p>{@link #UNRECORDED} is not an event: it is the opening of a state that records no visit, as a
 * state file written before the visit was recorded reads (design D3). Only the visit numbered 0
 * carries it, and no transition opens a visit with it.
 *
 * <p>Implements FR1 of model-task-run-aggregate.
 */
public enum VisitOpening {
    STARTED,
    ADVANCED,
    APPROVED,
    DECIDED,
    RESUMED,
    UNRECORDED
}
