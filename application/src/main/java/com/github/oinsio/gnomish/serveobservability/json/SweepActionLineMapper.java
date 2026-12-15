package com.github.oinsio.gnomish.serveobservability.json;

import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepStamp;
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch;
import com.github.oinsio.gnomish.serveobservability.SweepActionLine;
import com.github.oinsio.gnomish.untrustedtext.UntrustedExit;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.time.Duration;

/**
 * Maps a {@link SweepActionLine} to its JSON-contract DTO (NFR-O2 of add-serve-sandbox-lifecycle;
 * UX4 of harden-verification-integrity). The stamped instance is an object label's value, captured
 * from the runtime's listing, and is written verbatim to the ledger's machine medium — so this class
 * is an {@link UntrustedExit}, split out of {@link LedgerJsonMapper} as {@link RoundOutcomeLineMapper}
 * is, and that mapper stays outside the allowlist. JSON escaping keeps the line one line whatever
 * the label holds; the dashboard's {@code SweepActionAggregator} reads both stamp fields back.
 *
 * <p>Implements NFR-O2 of add-serve-sandbox-lifecycle; UX4 of harden-verification-integrity; NFR-O3
 * of fix-egress-denial-channel.
 */
@UntrustedExit
final class SweepActionLineMapper {

    private SweepActionLineMapper() {}

    /**
     * The DTO of {@code line}: every verdict field, the stamp's instance and epoch or nulls, and the
     * count of the denials the removal read from a guard (absent from the line when none was read).
     */
    static SweepActionLineDto toDto(SweepActionLine line) {
        Duration age = line.age();
        SweepStamp stamp = line.stamp();
        UntrustedText instance = stamp.instance();
        ClaimEpoch epoch = stamp.epoch();
        return new SweepActionLineDto(
                1,
                "sweepAction",
                InstanceDto.from(line.instance()),
                line.at().toString(),
                line.objectName(),
                line.role(),
                line.mode(),
                line.taskKey(),
                LedgerJsonMapper.toCategory(line.category()),
                line.reason(),
                age == null ? null : age.toSeconds(),
                instance == null ? null : instance.raw(),
                epoch == null ? null : epoch.token(),
                line.guardDenials());
    }
}
