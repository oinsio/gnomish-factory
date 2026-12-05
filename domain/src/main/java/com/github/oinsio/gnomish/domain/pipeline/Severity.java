package com.github.oinsio.gnomish.domain.pipeline;

import java.util.Optional;

/**
 * Whether a verify check's verdict gates the stage (design D5 of harden-verification-integrity): a
 * {@link #BLOCKING} check's non-pass fails the stage, an {@link #ADVISORY} check's verdict and
 * findings are recorded and published but count as passed for control flow. {@link #DEFAULT} is
 * {@link #BLOCKING}. The engine reads it; executors never see it.
 *
 * <p>Distinct from {@link Threshold}, which decides <em>what</em> fails a check; severity decides
 * whether a failing check matters.
 *
 * <p>Each constant has one wire token, the word a manifest spells ({@link #wire()}), and {@link
 * #fromWire(String)} is its one reader, so the token set lives in one place and the round trip is
 * pinned by a spec over every constant.
 *
 * <p>Implements FR6 of harden-verification-integrity.
 */
public enum Severity {
    BLOCKING("blocking"),
    ADVISORY("advisory");

    /** The severity of a check that declares none. */
    public static final Severity DEFAULT = BLOCKING;

    private final String wire;

    Severity(String wire) {
        this.wire = wire;
    }

    /** The token a manifest spells this severity with. */
    public String wire() {
        return wire;
    }

    /**
     * The severity {@code token} names, compared exactly (no case folding).
     *
     * @param token a manifest's {@code severity} value; never null
     * @return the severity, or empty when the token names none
     */
    public static Optional<Severity> fromWire(String token) {
        for (Severity severity : values()) {
            if (severity.wire.equals(token)) {
                return Optional.of(severity);
            }
        }
        return Optional.empty();
    }
}
