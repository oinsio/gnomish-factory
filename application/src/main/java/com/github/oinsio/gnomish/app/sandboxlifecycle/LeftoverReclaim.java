package com.github.oinsio.gnomish.app.sandboxlifecycle;

/**
 * Disposes the run's own unowned leftovers through the sweep's matrix, once, before a box creation
 * that found too little free space reads the runtime again (design D17 of
 * harden-verification-integrity, FR14): the same pass the daemon's sweep and the start-up passes
 * run, over the ownership of the command that creates the box — {@code take}'s and {@code serve}'s
 * {@link BoxOwnership}, {@code run}'s {@link SweepOwnership#NONE}.
 *
 * <p>A role interface the box creation asks, built per run by the composition root; specs fake it.
 *
 * <p>Implements FR14 of harden-verification-integrity.
 */
@FunctionalInterface
public interface LeftoverReclaim {

    /** Reclaims nothing: the installation's box equipment before a run hands it its own reclaim. */
    LeftoverReclaim NONE = () -> {};

    /**
     * Runs one sweep pass over the run's project.
     *
     * @throws RuntimeException when the pass could not run (an unreachable runtime, a failed listing)
     */
    void reclaim();
}
