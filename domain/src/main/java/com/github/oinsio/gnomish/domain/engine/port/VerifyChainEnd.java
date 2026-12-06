package com.github.oinsio.gnomish.domain.engine.port;

import com.github.oinsio.gnomish.domain.engine.AttemptKey;

/**
 * The engine's report that an attempt's verify chain ended (design D11 of
 * harden-verification-integrity): the one place that runs the chain, {@code VerifyOrchestrator},
 * calls {@link #chainEnded} in a {@code finally} once per chain, whatever the chain ended on — every
 * check passed, a blocking check failed, a check could not be verified, or a check adapter threw.
 * The check environment source holds the attempt's verification box across the chain's command
 * checks and disposes it here, so a later check sees what an earlier one installed and no box
 * outlives its chain; a chain run again (a resumed verification) gets a new box.
 *
 * <p>Implements FR8 of harden-verification-integrity.
 */
public interface VerifyChainEnd {

    /**
     * The chain of {@code key}'s attempt ended; whatever the receiver holds for it is released.
     * Called once per chain, an empty chain included; a receiver holding nothing does nothing.
     *
     * @param key the attempt whose chain ended; never null
     */
    void chainEnded(AttemptKey key);

    /**
     * The receiver for assemblies whose checks hold nothing across a chain: the host's check
     * environments are created and disposed per check, and the in-place run has no box.
     */
    static VerifyChainEnd unscoped() {
        return _ -> {};
    }
}
