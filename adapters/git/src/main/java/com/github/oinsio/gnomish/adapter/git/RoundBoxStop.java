package com.github.oinsio.gnomish.adapter.git;

/**
 * The stop of the round box after its round's closing harvest, as the round that closes sees it
 * (design D13 of harden-verification-integrity, as amended 2026-12-02; ADR 0021, Running →
 * AwaitingVerdict): {@link SandboxRound#closeRound} calls it once its closing snapshot returned,
 * and from then on nothing is written into the box. A role interface rather than the {@link
 * RoundBox} itself, so the round holds the one act it performs and nothing more.
 *
 * <p>Implements FR8, NFR-R5 of harden-verification-integrity.
 */
@FunctionalInterface
interface RoundBoxStop {

    /** Stops the box of the round that just closed; a second call is a no-op. */
    void stop();
}
