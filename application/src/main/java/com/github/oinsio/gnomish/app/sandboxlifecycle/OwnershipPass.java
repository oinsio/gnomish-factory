package com.github.oinsio.gnomish.app.sandboxlifecycle;

/**
 * The ownership verdicts of one sweep pass, begun after its object listing by {@link
 * SweepOwnership#afterListing}. Used by the one thread running the pass, for the objects that pass
 * listed, and discarded with it: nothing it read reaches a later pass.
 *
 * <p>Implements FR12, NFR-R3 of harden-verification-integrity.
 */
@FunctionalInterface
public interface OwnershipPass {

    /**
     * The verdict for one listed {@code tracked} object: the first row of ADR 0021's table that
     * matches.
     *
     * @param object the object's stamp and age; never null
     * @return its verdict; never null
     */
    OwnershipVerdict judge(StampedObject object);
}
