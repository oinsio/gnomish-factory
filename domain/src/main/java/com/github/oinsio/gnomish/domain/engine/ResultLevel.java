package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.pipeline.Threshold;
import java.util.Optional;

/**
 * The SARIF 2.1.0 level of one result of a verdict answer, in rising order of severity — the
 * domain's own mirror of the executor contract's level, which {@link VerdictDerivation} judges
 * against a check's {@link Threshold} (design D5 of migrate-verify-to-executor-contract). A level
 * is always explicit here: the contract's reader already resolved a result written without one to
 * {@link #WARNING}, as SARIF defines.
 *
 * <p>This is a mirror rather than the contract's type itself: {@code :domain} may reach JDK-only
 * leafs only, and {@code :executor-contract} carries Jackson on its surface, so an adapter maps the
 * contract's level onto this one (the {@link ExecutionResult} precedent).
 *
 * <p>Kept in sync with {@code com.github.oinsio.gnomish.executorcontract.SarifLevel}: the same four
 * levels in the same rising order, each contract level with exactly one counterpart here (no shared
 * classpath, so the reference is by name).
 *
 * <p>Each level has one word ({@link #wire()}), SARIF's own, and {@link #fromWire(String)} is its one
 * reader. The state file records a signal's findings with it and the briefing prints it (design D13 of
 * add-signal-transitions), so a word is never renamed with its constant.
 *
 * <p>Implements FR7 of migrate-verify-to-executor-contract; FR12, FR13 of add-signal-transitions.
 */
public enum ResultLevel {
    /** No severity: reaches no threshold. */
    NONE("none"),
    /** A note. */
    NOTE("note"),
    /** A warning. */
    WARNING("warning"),
    /** An error. */
    ERROR("error");

    private final String wire;

    ResultLevel(String wire) {
        this.wire = wire;
    }

    /** The word SARIF, the state file and the briefing spell this level with. */
    public String wire() {
        return wire;
    }

    /**
     * The level {@code word} names, compared exactly (no case folding).
     *
     * @param word a level word as read; never null
     * @return the level, or empty when the word names none
     */
    public static Optional<ResultLevel> fromWire(String word) {
        for (ResultLevel level : values()) {
            if (level.wire.equals(word)) {
                return Optional.of(level);
            }
        }
        return Optional.empty();
    }

    /**
     * Whether a result at this level fails a check judged against {@code threshold}: it does when
     * its level is at or above the threshold's.
     *
     * @param threshold the check's threshold; never null
     * @return {@code true} when this level reaches the threshold
     */
    public boolean reaches(Threshold threshold) {
        return compareTo(lowestFailing(threshold)) >= 0;
    }

    private static ResultLevel lowestFailing(Threshold threshold) {
        return switch (threshold) {
            case ERROR -> ERROR;
            case WARNING -> WARNING;
            case NOTE -> NOTE;
        };
    }
}
