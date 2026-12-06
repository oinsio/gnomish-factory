package com.github.oinsio.gnomish.app.sandboxlifecycle;

/**
 * The ownership verdict of one listed {@code tracked} object: the row of ADR 0021's table ("What
 * the sweep may judge", {@code docs/adr/0021-one-box-per-attempt.md}) that matched first, read top
 * down. One constant per row, in the table's order, so a reader of a verdict line knows which
 * question decided it (design D15, D18 of harden-verification-integrity).
 *
 * <p>Three rows find the object unowned — a probe past the minimum age (row 4), a leftover of this
 * instance (row 8) and an object of another instance whose claim is gone or replaced (row 10); the
 * object then follows the decision matrix. The others leave it untouched, or (row 3) to the
 * retention age, or (row 6) neither aged nor disposed while its task waits for a human.
 *
 * <p>Implements FR12, NFR-R3 of harden-verification-integrity.
 */
public enum OwnershipVerdict {

    /** Row 1: younger than the minimum age — not judged. */
    YOUNG("under minimum object age"),

    /** Row 2: stamped by this instance with the epoch its tenure book holds for the task — owned. */
    OWNED_BY_TENURE("live tenure of this instance"),

    /** Row 3: carries no stamp (created before the stamp existed) — retention age only. */
    UNSTAMPED("unstamped, left to the retention age"),

    /** Row 4: a probe past the minimum age — unowned. */
    PROBE("probe past the minimum age"),

    /** Row 5: the tracker listing failed — not judged, and the pass says so. */
    NO_LISTING("no tracker listing"),

    /** Row 6: its task awaits a human — neither aged nor disposed; a running container is stopped. */
    AWAITING_HUMAN("task awaits a human"),

    /** Row 7: its task is in a shape the claim reaper repairs — not judged. */
    UNDER_REPAIR("task under claim repair"),

    /** Row 8: stamped by this instance with an epoch its tenure book no longer holds — unowned. */
    LEFTOVER("leftover of this instance"),

    /** Row 9: stamped by another instance, and a claim of the stamped epoch is listed — owned. */
    OWNED_BY_LISTED_CLAIM("claim of the stamped epoch listed"),

    /** Row 10: stamped by another instance, its task settled with no claim of the stamped epoch. */
    UNOWNED("no claim of the stamped epoch");

    private final String reason;

    OwnershipVerdict(String reason) {
        this.reason = reason;
    }

    /** The words a verdict line gives for this row; never blank. */
    public String reason() {
        return reason;
    }

    /** Whether the object is unowned and follows the decision matrix (rows 4, 8 and 10). */
    public boolean unowned() {
        return this == PROBE || this == LEFTOVER || this == UNOWNED;
    }
}
