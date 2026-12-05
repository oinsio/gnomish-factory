package com.github.oinsio.gnomish.executorcontract;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * How a protected path changed between the task base and the attempt, as a {@code verdict} request's
 * {@code roleInputs.protectedChanges} names it. Renames are not detected, so a moved file is a
 * deletion and an addition. Unknown-token arm: a kind outside this set reads as none, and the entry
 * naming it is refused.
 *
 * <p>Kept in sync with {@code com.github.oinsio.gnomish.domain.verification.ChangeKind}: the same three
 * kinds, each with exactly one counterpart, mapped by {@code ProtectedChangesWire} in {@code :bootstrap}
 * (no shared classpath, so the reference is by name; design D3 of harden-verification-integrity).
 *
 * <p>Implements FR4, NFR-O1 of harden-verification-integrity.
 */
public enum ChangeKind implements WireToken {
    /** The path did not exist at the base and exists in the attempt. */
    ADDED("added"),
    /** The path exists at both, with different content or mode. */
    MODIFIED("modified"),
    /** The path existed at the base and is gone from the attempt. */
    DELETED("deleted");

    private final String wire;

    ChangeKind(String wire) {
        this.wire = wire;
    }

    @Override
    @JsonValue
    public String wire() {
        return wire;
    }

    /** The kind {@code token} names, or empty for a token outside the set. */
    public static Optional<ChangeKind> fromWire(String token) {
        return WireToken.lookup(values(), token);
    }

    /** Jackson's read: a token outside the set is no kind, which the entry refuses. */
    @JsonCreator
    static @Nullable ChangeKind readOrNull(String token) {
        return fromWire(token).orElse(null);
    }
}
