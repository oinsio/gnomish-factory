package com.github.oinsio.gnomish.domain.engine;

/**
 * The current stage visit of a task: its {@code number} and its {@code opening} (design D1 of
 * model-task-run-aggregate). The number counts from 1 for the task and grows by one at each
 * visit-opening transition of {@link TaskState}, so no later visit repeats it; the opening says
 * which event began the visit. The transition that opens a visit sets both, in the state that
 * already carries the position.
 *
 * <p>The visit numbered 0 is {@link #UNRECORDED}: a state that records no visit, as a state file
 * written before the visit was recorded reads (design D3). Its opening is {@link
 * VisitOpening#UNRECORDED}, and every other visit's opening is one of the five events.
 *
 * <p>Implements FR1 of model-task-run-aggregate.
 *
 * @param number the visit number; 0 only for {@link #UNRECORDED}, otherwise positive
 * @param opening the event that began the visit; never null
 */
public record StageVisit(int number, VisitOpening opening) {

    /** The visit of a state that records none (design D3). */
    public static final StageVisit UNRECORDED = new StageVisit(0, VisitOpening.UNRECORDED);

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
     * Refuses a negative number, and a number and opening of which only one says "unrecorded"; a
     * static method, not inline, because PIT's record filter would exempt a guard in the canonical
     * constructor from the mutation gate.
     */
    private static void requireOpeningOfNumber(int number, VisitOpening opening) {
        if (number < 0) {
            throw new IllegalArgumentException("StageVisit.number must not be negative");
        }
        if ((number == 0) != (opening == VisitOpening.UNRECORDED)) {
            throw new IllegalArgumentException(
                    "StageVisit: only the visit numbered 0 is unrecorded, got " + number + " " + opening);
        }
    }
}
