package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.domain.engine.Denial;
import java.util.List;

/**
 * What a settlement of kept boxes leaves to its caller (design D16 of fix-egress-denial-channel):
 * the denials of the kept guards no record at the task's tip reports, loss markers included, and
 * the handle that disposes the boxes whose guards hold them. A box whose guard held nothing to
 * record went with the settlement itself; a box whose salvage did not settle is not held here and
 * stays kept for the next resume, its denials in the list all the same.
 *
 * <p>The boxes held here are stopped and kept, guard included, until {@link #disposeBoxes} runs:
 * the caller records the denials first and disposes after — constructive before destructive
 * ({@code crash-consistency.md}, item 5). A kill before the handle runs leaves the boxes for the
 * next settlement, whose merge by identity keeps nothing the record already holds.
 *
 * <p>With {@link KeptBoxSettlement}, the only place a {@link KeptBox} is disposed
 * ({@code GuardLogReadOwnerSpec}).
 *
 * <p>Implements FR16, FR17 of fix-egress-denial-channel.
 */
public final class KeptGuardDenials {

    private final List<Denial> denials;
    private final List<KeptBox> held;

    KeptGuardDenials(List<Denial> denials, List<KeptBox> held) {
        this.denials = List.copyOf(denials);
        this.held = List.copyOf(held);
    }

    /**
     * The denials the settlement's guard reads held and no record at the tip reports, in read order.
     *
     * @return the denials; empty when no guard held one to record; never null
     */
    public List<Denial> denials() {
        return denials;
    }

    /** Disposes the boxes whose guards held the denials, guard included (best-effort, idempotent). */
    public void disposeBoxes() {
        held.forEach(KeptBox::dispose);
    }
}
