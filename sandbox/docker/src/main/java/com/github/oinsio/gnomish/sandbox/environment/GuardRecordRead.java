package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.domain.engine.Denial;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * What one read of one box's guard found (design D13 of fix-egress-denial-channel): the value
 * {@link GuardRecords} owns and every reader of a guard takes.
 *
 * <p>Implements FR4, FR7, FR8, NFR-R1 of fix-egress-denial-channel.
 *
 * @param denials the {@code deny} records above the caller's last-read numbers, in log order, each
 *     with its {@code (start, seq)} identity (design D4)
 * @param losses one loss marker per gap in a start's numbering, with its count (FR4)
 * @param overflows one finding per start whose cap was reached, from the largest {@code
 *     suppressed} read for it (FR8)
 * @param selfCheckSeen whether a {@code selfcheck} record was read (design D6)
 * @param lastRead the last-read numbers after this read, to hand to the next read of the same guard
 * @param failure why the log could not be read, or null when it was; a failed read holds no
 *     records and the caller's numbers unchanged
 */
record GuardRecordRead(
        List<Denial> denials,
        List<Denial> losses,
        List<Denial> overflows,
        boolean selfCheckSeen,
        GuardLastRead lastRead,
        @Nullable GuardLogFailure failure) {

    GuardRecordRead {
        denials = List.copyOf(denials);
        losses = List.copyOf(losses);
        overflows = List.copyOf(overflows);
    }

    /**
     * Everything this read puts on the findings channel: the denials, then the loss markers, then
     * the overflow findings — the list a record of the read carries.
     */
    List<Denial> findings() {
        List<Denial> all = new ArrayList<>(denials);
        all.addAll(losses);
        all.addAll(overflows);
        return List.copyOf(all);
    }
}
