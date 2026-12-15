package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.untrustedtext.UntrustedText;

/**
 * Why a guard read returned nothing (NFR-R1 of fix-egress-denial-channel): the two degraded
 * answers a guard-log read has always had — the daemon could not be reached, or {@code docker
 * logs} ran and refused. Neither fails anything; the read answers no records and the position as
 * the caller held it. Each consumer logs the failure at the level its own decision calls for (the
 * live round read warns, the kept-box read and the sweep note it at DEBUG), so {@link
 * GuardRecords} carries the cause instead of writing a line for it ({@code logging.md}, "One
 * failure, one log").
 *
 * <p>Implements NFR-R1 of fix-egress-denial-channel.
 */
sealed interface GuardLogFailure permits GuardLogFailure.Unreachable, GuardLogFailure.Refused {

    /**
     * The runtime could not be asked at all.
     *
     * @param cause the outage, for the consumer's line
     */
    record Unreachable(DockerUnavailableException cause) implements GuardLogFailure {}

    /**
     * {@code docker logs} ran and did not succeed — a missing guard, a killed command.
     *
     * @param stderr what docker said, still in its carrier
     */
    record Refused(UntrustedText stderr) implements GuardLogFailure {}
}
