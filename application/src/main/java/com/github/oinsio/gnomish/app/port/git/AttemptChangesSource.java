package com.github.oinsio.gnomish.app.port.git;

/**
 * The one owner of what the current attempt changed (design D2 as amended 2026-12-04 and D8 of
 * harden-verification-integrity, the single-owner row {@code AttemptChangesSource}): built once per
 * run at the run's assembly over the run's round cell, and asked by the {@code diff-scope} built-in
 * and by the assembly of every {@code verdict} request's protected changes, neither of which takes a
 * commit from anywhere else. Each call reads the round cell's current attempt anew: both commits of a
 * range are immutable, so two reads of one attempt are equal, and nothing is cached.
 *
 * <p>Implements FR3, FR4, NFR-R2 of harden-verification-integrity.
 */
public interface AttemptChangesSource {

    /** The local default of a run with no round cell (the in-place run): no range. */
    AttemptChangesSource NONE = AttemptChanges.NoRange::new;

    /**
     * What the current attempt changed against the task base.
     *
     * @return the listing, or why there is none; never null, and never an empty listing standing for
     *     an unknown one
     */
    AttemptChanges current();
}
