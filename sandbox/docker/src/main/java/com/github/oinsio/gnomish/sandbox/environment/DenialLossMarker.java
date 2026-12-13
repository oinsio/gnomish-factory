package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.domain.engine.Finding;

/**
 * The synthetic denials the guard emits about its <em>own</em> losses (FR8, design D6 of
 * fix-denial-attribution-durability). When the factory can see that denials were lost, the loss
 * travels on the same channel the denials would have — a finding in the same list, funnel-fenced
 * like any other — so the report distinguishes "no denials" from "no data" without a second
 * field, a second render path, or a WARN nobody reading the report will see.
 *
 * <p>A marker carries no {@link com.github.oinsio.gnomish.domain.engine.DenialIdentity}: no
 * source stamped it, and it stands for events whose identities are exactly what was lost. It
 * therefore merges away against nothing and is attached to every record that reports the read
 * which produced it — the same duplicate-over-silence stance as design D3.
 *
 * <p>Markers gate nothing, exactly like the denials they stand in for (proposal NG1).
 *
 * <p>A marker quotes only what the guard's numbering gives it — a guard start, held to 32 hex
 * digits by {@link GuardRecordParse}, and counts — so it carries no free text of its own (NFR-C1
 * of add-sandbox-core). The marker that quoted a committed denial source is deleted with the
 * durable read position (design D10, FR13 of fix-egress-denial-channel).
 *
 * <p>Implements FR8, NFR-O3, UX3 of fix-denial-attribution-durability; NFR-C1 of
 * add-sandbox-core.
 */
final class DenialLossMarker {

    private DenialLossMarker() {}

    /**
     * A gap in one guard start's numbering (FR4 of fix-egress-denial-channel, design D5): the
     * read saw record {@code at} with {@code after} the last number read for that start, so the
     * records between them were written and never read — evicted from the tail window, or a write
     * that failed after its number was taken (design D8). The count comes from the writer.
     *
     * @param key the environment key whose guard lost the records
     * @param start the guard start whose numbering has the gap; 32 hex digits, held to that shape
     *     by {@link GuardRecordParse}
     * @param after the last number read for that start before the gap, 0 for none
     * @param at the first number read after the gap; at least {@code after + 2}
     */
    static Denial recordsLost(String key, String start, long after, long at) {
        return Denial.unidentified(new Finding(
                "egress denial records lost: " + (at - after - 1) + " record(s) of the guard were not read",
                key,
                "guard start " + start + ": after record " + after + ", before record " + at));
    }

    /**
     * The guard's cap was reached in one start (FR8 of fix-egress-denial-channel, design D7): the
     * addon refused {@code suppressed} further denials without a record of each, and writes its
     * running count only at doubling points, so the count is a lower bound.
     *
     * @param key the environment key whose guard suppressed the records
     * @param start the guard start that reached its cap
     * @param suppressed the largest running count read for that start; positive
     */
    static Denial suppressed(String key, String start, long suppressed) {
        return Denial.unidentified(new Finding(
                "egress denials suppressed: at least " + suppressed
                        + " further denial(s) were refused beyond the guard's cap and are not listed",
                key,
                "guard start " + start));
    }
}
