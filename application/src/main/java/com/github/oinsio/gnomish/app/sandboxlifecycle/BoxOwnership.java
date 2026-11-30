package com.github.oinsio.gnomish.app.sandboxlifecycle;

import com.github.oinsio.gnomish.app.lease.ClaimEpochBook;
import java.time.Duration;

/**
 * The ownership verdict of the sweep (design D15, D18 of harden-verification-integrity; ADR 0021,
 * decisions 5 and 7), replacing the liveness oracle that read a listing another loop had published.
 * Derived on every pass from three sources, read in this order after the pass listed the objects:
 * this instance's live tenures, read from its tenure book; the object's stamp; and one open-task
 * listing made by the pass itself, only when a {@code tracked} object that is no probe carries no
 * epoch of a live tenure of this instance. Nothing is kept from one pass to the next.
 *
 * <p>The one owner of that derivation for both sweep entry points, the daemon's tick ({@code
 * SandboxLifecycleTick}) and {@code take}'s start-up pass; {@code SweepOwnershipBoundarySpec} pins
 * that no other production file reads the tenure book for a sweep. "This instance" is read through
 * {@link SweepInstance} when a pass begins, never when this is built.
 *
 * <p>Stateless between passes and safe to share: each {@link #afterListing} call reads the book (a
 * concurrent map, copied) and the instance, and returns a pass that one thread uses.
 *
 * <p>Implements FR12, NFR-R3, NFR-C2 of harden-verification-integrity.
 */
public final class BoxOwnership implements SweepOwnership {

    private final ClaimEpochBook book;
    private final OwnershipListing listing;
    private final SweepInstance instance;

    /**
     * @param book the process's one tenure book, the slots' and the sweep's; never null
     * @param listing the tracker's open-task listing, read at most once per pass; never null
     * @param instance this process's instance id, read when a pass begins; never null
     */
    public BoxOwnership(ClaimEpochBook book, OwnershipListing listing, SweepInstance instance) {
        this.book = book;
        this.listing = listing;
        this.instance = instance;
    }

    @Override
    public OwnershipPass afterListing(Duration minimumAge) {
        return new TenureOwnershipPass(book.liveTenures(), instance.instanceId(), listing, minimumAge);
    }
}
