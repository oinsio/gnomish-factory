package com.github.oinsio.gnomish.domain.engine;

import java.util.Optional;

/**
 * The one reading of "did this write take a signalled transition" (NFR-O1 of
 * add-signal-transitions): the {@link EngineEvent.TransitionTaken} a landed write owes is derived
 * from the state it landed, compared with the state it was applied to, never from a label the
 * caller passes beside it (the logging rule, a label is derived from the thing written). A write
 * took a transition exactly when the state after it is in a visit opened {@link
 * VisitOpening#SIGNALLED} that the state before it was not in; the event names that visit's reason,
 * its number and the stage it is at.
 *
 * <p>Comparing the two states is what keeps a recovered transition from being announced again: a
 * pickup that continues from a recorded transition applies nothing, so it has no "before" in
 * another visit to compare with, and a refused transition holds the state, so it opens no visit. A
 * return or a decision at the target stage opens a visit that keeps the entry reason, and it takes no
 * transition: {@link StageVisit#openedBySignal} tells the two apart.
 *
 * <p>A stateless static-only utility, outside the event record because PIT cannot mutate a
 * record's methods ({@code testing.md}).
 *
 * <p>Implements NFR-O1 of add-signal-transitions.
 */
public final class TransitionEvents {

    /** Never instantiated: a static-only utility. */
    private TransitionEvents() {
        throw new AssertionError("no instances");
    }

    /**
     * The transition {@code after} took over {@code before}, if it took one.
     *
     * @param taskId the task the states belong to; never blank
     * @param before the state the write was applied to; never null
     * @param after the state the write landed; never null
     * @return the event, present exactly when {@code after} is at a stage in a signalled visit that
     *     {@code before} was not in
     */
    public static Optional<EngineEvent.TransitionTaken> taken(String taskId, TaskState before, TaskState after) {
        var visit = after.visit();
        var reason = visit.openedBySignal();
        if (reason.isEmpty()
                || visit.number() == before.visit().number()
                || !(after.position() instanceof Position.AtStage(var target))) {
            return Optional.empty();
        }
        return Optional.of(new EngineEvent.TransitionTaken(taskId, reason.get(), target, visit.number()));
    }
}
