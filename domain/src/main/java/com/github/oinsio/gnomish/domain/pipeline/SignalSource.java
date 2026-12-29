package com.github.oinsio.gnomish.domain.pipeline;

import java.util.Optional;

/**
 * Who gave a signal (glossary "Signal source"): the stage's own round ({@link #STAGE}), the
 * arbiter's decision ({@link #ARBITER}) or a human's reply ({@link #HUMAN}). A transition rule's
 * {@code by} list names the sources allowed to give its signal (design D1 of
 * add-signal-transitions).
 *
 * <p>Each constant has one wire token, the word a manifest's {@code by} list spells ({@link
 * #wire()}), and {@link #fromWire(String)} is its one reader, so the token set lives in one place
 * and the round trip is pinned by a spec over every constant.
 *
 * <p>Implements FR1, FR12 of add-signal-transitions.
 */
public enum SignalSource {
    STAGE("stage"),
    ARBITER("arbiter"),
    HUMAN("human");

    private final String wire;

    SignalSource(String wire) {
        this.wire = wire;
    }

    /** The token a manifest's {@code by} list spells this source with. */
    public String wire() {
        return wire;
    }

    /**
     * Whether a signal of this source is given by a decision the task records: the arbiter's and a
     * human's are, a round's own signal is none. The one answer to that question (design D13 of
     * add-signal-transitions): a visit such a signal opened names the decision by its number.
     *
     * @return {@code true} for {@link #ARBITER} and {@link #HUMAN}
     */
    public boolean givenByDecision() {
        return this != STAGE;
    }

    /**
     * The source {@code token} names, compared exactly (no case folding).
     *
     * @param token an entry of a manifest's {@code by} list; never null
     * @return the source, or empty when the token names none
     */
    public static Optional<SignalSource> fromWire(String token) {
        for (SignalSource source : values()) {
            if (source.wire.equals(token)) {
                return Optional.of(source);
            }
        }
        return Optional.empty();
    }
}
