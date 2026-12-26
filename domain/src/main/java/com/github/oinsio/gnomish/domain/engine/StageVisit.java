package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.DoNotMutate;
import org.jspecify.annotations.Nullable;

/**
 * The current stage visit of a task: its {@code number}, its {@code opening} and, for a visit a
 * signal opened, its {@code reason} (design D1 of model-task-run-aggregate; D7 of
 * add-signal-transitions). The number counts from 1 for the task and grows by one at each
 * visit-opening transition of {@link TaskState}, so no later visit repeats it; the opening says
 * which event began the visit. The transition that opens a visit sets all three, in the state that
 * already carries the position.
 *
 * <p>Every visit is recorded: its number is positive and its opening is one of the six events
 * (design D3; FR4, G6). A visit opened {@link VisitOpening#SIGNALLED} carries its {@link
 * EntryReason} and every other visit carries none: the two are true only together, so no reader
 * meets a signalled visit that cannot say why it runs. So every state has the wire form the state
 * mapper writes.
 *
 * <p>Implements FR1 of model-task-run-aggregate; FR6 of add-signal-transitions.
 *
 * @param number the visit number; positive
 * @param opening the event that began the visit; never null
 * @param reason why a signal opened the visit; present exactly when {@code opening} is {@link
 *     VisitOpening#SIGNALLED}
 */
public record StageVisit(
        int number, VisitOpening opening, @Nullable EntryReason reason) {

    public StageVisit {
        requirePositive(number);
        requireReasonOfSignalled(opening, reason);
    }

    /**
     * A visit that no signal opened, so it carries no reason.
     *
     * @throws IllegalArgumentException when {@code opening} is {@link VisitOpening#SIGNALLED}
     */
    public StageVisit(int number, VisitOpening opening) {
        this(number, opening, null);
    }

    /** The first visit of a task: number 1, opened by the start (row 1 of the state table). */
    public static StageVisit first() {
        return new StageVisit(1, VisitOpening.STARTED);
    }

    /**
     * The visit that follows this one, numbered one higher and opened by {@code opening}.
     *
     * <p>{@code @DoNotMutate} for the JVMTI redefinition limit (hcoles/pitest#1285), as {@link
     * Decision}'s guards: measured 2026-12-26 on {@code -PpitScope=…StageVisit}, every mutant of
     * {@link #next}, {@link #signalled}, {@link #requirePositive} and {@link #requireReasonOfSignalled}
     * ends the minion with RUN_ERROR. Covered by {@code StageVisitSpec}.
     *
     * @param opening the event that opens the next visit; never null and never {@link
     *     VisitOpening#SIGNALLED}, which {@link #signalled} opens
     * @return the next visit; never null
     */
    @DoNotMutate
    public StageVisit next(VisitOpening opening) {
        return new StageVisit(number + 1, opening);
    }

    /**
     * The visit that follows this one, numbered one higher, opened by a signal for {@code reason}
     * (design D7 of add-signal-transitions).
     *
     * <p>{@code @DoNotMutate} as {@link #next}.
     *
     * @param reason the rule followed and the source of the signal; never null
     * @return the next visit; never null
     */
    @DoNotMutate
    public StageVisit signalled(EntryReason reason) {
        return new StageVisit(number + 1, VisitOpening.SIGNALLED, reason);
    }

    /**
     * Refuses a number that is not positive; a static method, not inline, because PIT's record
     * filter would exempt a guard in the canonical constructor from the mutation gate.
     *
     * <p>{@code @DoNotMutate} as {@link #next}.
     */
    @DoNotMutate
    private static void requirePositive(int number) {
        if (number < 1) {
            throw new IllegalArgumentException("StageVisit.number must be positive, got " + number);
        }
    }

    /**
     * Refuses a signalled visit with no reason and a reason on any other visit; a static method for
     * the same reason as {@link #requirePositive}.
     *
     * <p>{@code @DoNotMutate} as {@link #next}.
     */
    @DoNotMutate
    private static void requireReasonOfSignalled(VisitOpening opening, @Nullable EntryReason reason) {
        if ((opening == VisitOpening.SIGNALLED) != (reason != null)) {
            throw new IllegalArgumentException(
                    "StageVisit.reason must be present exactly when the visit is signalled, opening " + opening);
        }
    }
}
