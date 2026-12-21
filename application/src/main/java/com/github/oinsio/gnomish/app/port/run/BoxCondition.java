package com.github.oinsio.gnomish.app.port.run;

/**
 * How a box of the {@link BoxInventory} stands in the container runtime (design D21 of
 * model-task-run-aggregate): the closed set of readings of the runtime's state, so no caller reads
 * that state a fourth way.
 *
 * <p>Implements FR18, FR19 of model-task-run-aggregate.
 */
public enum BoxCondition {
    /** The box's task container is running, or its state could not be read while it still exists. */
    RUNNING,
    /** The box's task container exists and is stopped. */
    STOPPED,
    /** The box has no task container: what is left of it is a guard, a volume or a network. */
    REMNANT
}
