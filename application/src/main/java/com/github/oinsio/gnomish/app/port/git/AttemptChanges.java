package com.github.oinsio.gnomish.app.port.git;

import com.github.oinsio.gnomish.domain.verification.ChangedPath;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;

/**
 * What the current attempt changed, as {@link AttemptChangesSource} answers it (design D2 as amended
 * 2026-12-04 of harden-verification-integrity): the listing over the attempt range, or one of the two
 * answers that carry no list. The two are kept apart because their readers act differently on
 * neither: a run with no range (the in-place run) and a range that could not be read both fail a
 * reader that needs the list as {@code infrastructure}, and neither is ever read as "nothing
 * changed" — an unknown list is never sent as an empty one (D2 point 5).
 *
 * <p>Implements FR3, FR4, NFR-R2 of harden-verification-integrity.
 */
public sealed interface AttemptChanges {

    /** The run has no attempt range: no round cell, so no attempt commit to diff (the in-place run). */
    record NoRange() implements AttemptChanges {}

    /**
     * The run has a range, and it could not be read: no attempt commit in the cell, no readable
     * {@code task.json} at it, a base that is no object id, or a listing git refused.
     *
     * @param reason why, for the check's failure; never null
     */
    record Unreadable(UntrustedText reason) implements AttemptChanges {}

    /**
     * The attempt's changes over its range. The factory's own envelope paths are left out of both the
     * paths and the count: the gnome cannot change them, and the cap bounds what a reader of the
     * gnome's work must read.
     *
     * @param range the range listed; never null
     * @param paths every other changed path with its change kind, in git's order; renames read as a
     *     deletion and an addition; immutable
     * @param changedLines lines added plus lines removed over those paths; a binary change counts none
     */
    record Listed(AttemptRange range, List<ChangedPath> paths, long changedLines) implements AttemptChanges {

        public Listed {
            paths = List.copyOf(paths);
        }
    }
}
