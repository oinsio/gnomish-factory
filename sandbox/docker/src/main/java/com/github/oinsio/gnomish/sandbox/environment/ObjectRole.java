package com.github.oinsio.gnomish.sandbox.environment;

import org.jspecify.annotations.Nullable;

/**
 * The lifecycle role of a factory Docker object (`sandbox-lifecycle` decision matrix, `
 * execution-environment` delta "Container realization of lifecycle roles"), stamped on every object
 * at its creation as {@link FactoryDockerLabels#ROLE_LABEL} and read back from that label alone
 * (design D14 of harden-verification-integrity). {@link #MAIN_BOX} is the only role whose
 * durable-work protection differs (stop, never dispose, while running); {@link #GUARD}, {@link
 * #JUDGE}, {@link #VERIFICATION} and the three helpers — {@link #SEED_HELPER}, {@link
 * #SALVAGE_HELPER} and {@link #PROBE} — hold no durable work and are disposed at once when unowned;
 * {@link #UNRECOGNIZED} is the read side's answer for a label this build cannot read (absent, or a
 * newer build's role), takes the fail-safe fallback row so a newer build's objects are never
 * insta-disposed by an older sweep, and is never stamped.
 *
 * <p>Implements FR4 of add-serve-sandbox-lifecycle; FR11 of harden-verification-integrity.
 */
enum ObjectRole {
    MAIN_BOX("main"),
    JUDGE("judge"),
    VERIFICATION("verification"),
    GUARD("guard"),
    SEED_HELPER("seed-helper"),
    /** The container over a kept box's volume that a salvage runs in (design D20). */
    SALVAGE_HELPER("salvage-helper"),
    /** A one-shot container asking the runtime a question: the image's git version, the free space. */
    PROBE("probe"),
    UNRECOGNIZED(null);

    private final @Nullable String label;

    ObjectRole(@Nullable String label) {
        this.label = label;
    }

    /** Whether a creation may stamp this role: every role but {@link #UNRECOGNIZED}. */
    boolean stampable() {
        return label != null;
    }

    /**
     * The token {@link FactoryDockerLabels#ROLE_LABEL} carries for this role.
     *
     * @throws IllegalStateException for {@link #UNRECOGNIZED}, which no creation stamps
     */
    String label() {
        if (label == null) {
            throw new IllegalStateException("the unrecognized role is never stamped");
        }
        return label;
    }

    /**
     * The role a role label names, {@link #UNRECOGNIZED} for an absent label or one this build does
     * not know (the forward-compatible arm).
     *
     * @param token the label's value, or null when the object carries none
     */
    static ObjectRole fromLabel(@Nullable String token) {
        for (ObjectRole role : values()) {
            if (role.label != null && role.label.equals(token)) {
                return role;
            }
        }
        return UNRECOGNIZED;
    }

    /** Whether this is the probe, which the ownership verdict judges by its role (row 4, design D14). */
    boolean probe() {
        return this == PROBE;
    }

    /** Guard, judge, verification and the three helpers hold no durable work (design D2, D14). */
    boolean disposableOnSight() {
        return this != MAIN_BOX && this != UNRECOGNIZED;
    }

    /**
     * Whether an unowned object of this role is removed by its own name and kind: the guard and the
     * helpers share their key with the box they serve, so disposing the key would take that box
     * too, and an unrecognized object's key may be somebody else's.
     */
    boolean removedByOwnName() {
        return this == GUARD || this == SEED_HELPER || this == SALVAGE_HELPER || this == PROBE || this == UNRECOGNIZED;
    }
}
