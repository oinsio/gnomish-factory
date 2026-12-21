package com.github.oinsio.gnomish.domain.engine;

/**
 * The current stage visit of a task: its {@code number} and its {@code opening} (design D1 of
 * model-task-run-aggregate). The number counts from 1 for the task and grows by one at each
 * visit-opening transition of {@link TaskState}, so no later visit repeats it; the opening says
 * which event began the visit. The transition that opens a visit sets both, in the state that
 * already carries the position.
 *
 * <p>Every visit is recorded: its number is positive and its opening is one of the five events,
 * never {@link VisitOpening#UNRECORDED}, which only the branch facts carry for an envelope that is
 * absent or not readable (design D3; FR4, G6). So every state has the wire form the state mapper
 * writes.
 *
 * <p>Implements FR1 of model-task-run-aggregate.
 *
 * @param number the visit number; positive
 * @param opening the event that began the visit; never null, never {@link VisitOpening#UNRECORDED}
 */
public record StageVisit(int number, VisitOpening opening) {

    public StageVisit {
        requireOpeningOfNumber(number, opening);
    }

    /** The first visit of a task: number 1, opened by the start (row 1 of the state table). */
    public static StageVisit first() {
        return new StageVisit(1, VisitOpening.STARTED);
    }

    /**
     * The visit that follows this one, numbered one higher and opened by {@code opening}.
     *
     * @param opening the event that opens the next visit; never {@link VisitOpening#UNRECORDED}
     * @return the next visit; never null
     */
    public StageVisit next(VisitOpening opening) {
        return new StageVisit(number + 1, opening);
    }

    /**
     * Refuses a number that is not positive and the {@link VisitOpening#UNRECORDED} opening, which
     * names no event; a static method, not inline, because PIT's record filter would exempt a guard
     * in the canonical constructor from the mutation gate.
     */
    private static void requireOpeningOfNumber(int number, VisitOpening opening) {
        if (number < 1) {
            throw new IllegalArgumentException("StageVisit.number must be positive, got " + number);
        }
        if (opening == VisitOpening.UNRECORDED) {
            throw new IllegalArgumentException("StageVisit: a recorded visit names its opening event, got " + opening);
        }
    }
}
