package com.github.oinsio.gnomish.adapter.git;

/**
 * What the salvage of one box came to (design D21 of harden-verification-integrity), and so whether
 * the box may go: a box is disposed only when its content is on the branch — landed now, or owed
 * nothing — and kept otherwise, for the next resume or until its retention age.
 *
 * <p>Implements FR9, FR17, NFR-R6 of harden-verification-integrity.
 */
public enum SalvageOutcome {

    /** The factory wrote the salvage commit from the box's content, with its register. */
    LANDED,

    /** The box's {@code HEAD} is in the branch, or named by a salvage commit already on it. */
    OWED_NOTHING,

    /** The branch changed a path the box also changed; nothing of the box was admitted. */
    SUPERSEDED,

    /** The environment stopped answering before its content was harvested; nothing was read. */
    ENVIRONMENT_LOST;

    /** Whether the box's content is on the branch, so the box may be disposed. */
    public boolean settled() {
        return this == LANDED || this == OWED_NOTHING;
    }
}
