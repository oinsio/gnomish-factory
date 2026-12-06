package com.github.oinsio.gnomish.app.port.git;

import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.Objects;

/**
 * What a revocation stop did with the interrupted round's uncommitted leftovers, as the one
 * no-salvage rule ({@code NoSalvageOverVerification}) decided it on either medium — the fact the
 * stop's one tracker note reports ({@code RevocationStopNote}, FR15 of add-tracker-port).
 *
 * <p>Four facts, never folded into a flag: the leftovers were salvage-committed; they were kept out
 * over an interrupted verification (design D22 of migrate-verify-to-executor-contract); the round box
 * was already stopped after its closing harvest, so nothing was salvaged (design D13 as amended
 * 2026-12-02 of harden-verification-integrity); or the salvage met content that breaks the gnome
 * range rule and landed nothing (design D28 rule 4 of harden-verification-integrity, the
 * revocation-stop exception). The last one is a stop's answer and
 * never a park: the claim is already lost, so the stop that met the violation writes no park and no
 * abort record, and the box stays for the next holder's resume, which meets the same content under a
 * claim it holds and parks once.
 *
 * <p>Implements FR15 of add-tracker-port; FR19 of migrate-verify-to-executor-contract; FR18, FR23 of
 * harden-verification-integrity.
 */
public sealed interface RevocationLeftovers {

    /** The leftovers were salvage-committed (or owed nothing) and the branch left in place. */
    record Salvaged() implements RevocationLeftovers {}

    /** The register named an interrupted verification: the leftovers were kept out of every commit. */
    record KeptOverVerification() implements RevocationLeftovers {}

    /**
     * The round box was stopped after its closing harvest, so it holds nothing the harvest did not
     * take: nothing was salvaged, and the box is kept as any box of a run that ended before its verdict.
     */
    record StoppedAfterHarvest() implements RevocationLeftovers {}

    /**
     * The salvage met a range or box content that breaks the gnome range rule: nothing landed and the
     * box was kept.
     *
     * @param violation the violation's own sentence ({@link BoundaryViolationException#reason()}); never
     *     null
     */
    record Refused(UntrustedText violation) implements RevocationLeftovers {
        public Refused {
            Objects.requireNonNull(violation, "violation");
        }
    }
}
