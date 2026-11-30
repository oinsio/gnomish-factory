package com.github.oinsio.gnomish.app.sandboxlifecycle;

import java.time.Duration;

/**
 * Where a sweep pass gets the ownership of its {@code tracked} objects, asked once per pass after
 * the pass has listed the objects (design D15 of harden-verification-integrity; ADR 0021,
 * decision 5): the answer is derived then, never remembered from an earlier pass.
 *
 * <p>{@link BoxOwnership} is the one owner of that derivation, for {@code take} and {@code serve}.
 * {@link #NONE} is the {@code run} pass's: {@code run} holds no claim and no tracker, so it passes
 * no ownership verdict — every {@code tracked} object is left unjudged, and the pass governs only
 * its own {@code manual} objects, by age.
 *
 * <p>Implements FR12, NFR-R3 of harden-verification-integrity.
 */
@FunctionalInterface
public interface SweepOwnership {

    /** The {@code run} pass's: no tracked object is judged, each one reported unjudged. */
    SweepOwnership NONE = minimumAge -> object -> OwnershipVerdict.NO_LISTING;

    /**
     * Begins the ownership half of one pass, after its object listing.
     *
     * @param minimumAge the age under which an object is not judged (row 1); never null
     * @return the pass's verdicts, read from what this call read; never null
     */
    OwnershipPass afterListing(Duration minimumAge);
}
