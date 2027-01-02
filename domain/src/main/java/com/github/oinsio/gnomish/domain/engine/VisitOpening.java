package com.github.oinsio.gnomish.domain.engine;

import java.util.Optional;

/**
 * Which event began a {@link StageVisit} (design D1, D10 of model-task-run-aggregate): the task
 * {@link #STARTED}, the previous stage passed and the task {@link #ADVANCED}, an approval opened a
 * gate ({@link #APPROVED}), a decision was recorded, by a human or by the arbiter ({@link
 * #DECIDED}), a resumed write returned the task with no reply ({@link #RESUMED}), or a transition
 * rule moved the task on a signal ({@link #SIGNALLED}, design D7 of add-signal-transitions; the
 * visit then carries its {@link EntryReason}, which {@link #DECIDED} and {@link #RESUMED} keep).
 *
 * <p>Each constant has one word ({@link #wire()}) and {@link #fromWire(String)} is its one reader. The
 * state file persists the word and the status report publishes it, so a word is never renamed with
 * its constant.
 *
 * <p>Implements FR1 of model-task-run-aggregate; FR6, FR12, FR16 of add-signal-transitions.
 */
public enum VisitOpening {
    STARTED("started"),
    ADVANCED("advanced"),
    APPROVED("approved"),
    DECIDED("decided"),
    RESUMED("resumed"),
    SIGNALLED("signalled");

    private final String wire;

    VisitOpening(String wire) {
        this.wire = wire;
    }

    /**
     * Whether a visit this event opens stands at the stage of the visit before it, and so keeps that
     * visit's {@link EntryReason} (design D13 of add-signal-transitions). A return and a decision move
     * nowhere. Every other event sets the position, and {@link #SIGNALLED} brings a reason of its own.
     *
     * <p>Package-private: {@link StageVisit} alone asks, when it opens a visit and when it checks one.
     *
     * <p>Implements FR12 of add-signal-transitions.
     */
    boolean keepsEntryReason() {
        return this == DECIDED || this == RESUMED;
    }

    /** The word the state file and the status report spell this opening with. */
    public String wire() {
        return wire;
    }

    /**
     * The opening {@code word} names, compared exactly (no case folding).
     *
     * @param word an opening word as read; never null
     * @return the opening, or empty when the word names none
     */
    public static Optional<VisitOpening> fromWire(String word) {
        for (VisitOpening opening : values()) {
            if (opening.wire.equals(word)) {
                return Optional.of(opening);
            }
        }
        return Optional.empty();
    }
}
