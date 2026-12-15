package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.domain.engine.port.Sleeper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The self-check's read-back of its own probe record (design D6 of fix-egress-denial-channel):
 * after the guard refused the denied-destination probe with its 403, the record the addon typed
 * {@code selfcheck} for that refusal must be readable through {@link GuardRecords}, the one reader
 * every denial finding takes. A refusal that leaves no record proves the allowlist and nothing
 * about the denial channel, so the box is rejected as {@code denied-host} (FR6).
 *
 * <p>The record is written by the addon after it set the refusal (design D8), so it may lag the
 * 403 the probe saw: the read is retried on the readiness pause of the probe, within its attempt
 * budget, through the injected {@link Sleeper}. A healthy box costs one bounded read (NFR-P1). A
 * runtime that cannot be reached is the self-check's runtime failure, as for every other probe
 * ({@link DockerUnavailableException}); a refused {@code docker logs} is retried and then rejects
 * the box with docker's answer in the message.
 *
 * <p>Implements FR6, FR7, NFR-P1 of fix-egress-denial-channel.
 */
final class ProbeRecordReadBack {

    private static final Logger log = LoggerFactory.getLogger(ProbeRecordReadBack.class);

    private final GuardRecords records;
    private final BoxNameCell name;
    private final Sleeper sleeper;

    /**
     * @param records the one reader of a guard's records
     * @param name the cell naming the box under check, read when the read-back runs
     * @param sleeper the pause seam of the retry
     */
    ProbeRecordReadBack(GuardRecords records, BoxNameCell name, Sleeper sleeper) {
        this.records = records;
        this.name = name;
        this.sleeper = sleeper;
    }

    /**
     * Requires a {@code selfcheck} record in the box's guard log.
     *
     * @throws SelfCheckFailedException as {@code denied-host} when no read within the budget saw one
     * @throws DockerUnavailableException when the runtime cannot be asked
     */
    void require() {
        GuardRecordRead read = null;
        for (int attempt = 0; attempt < EgressSelfCheckProbes.GUARD_READINESS_ATTEMPTS; attempt++) {
            if (attempt > 0) {
                sleeper.sleep(EgressSelfCheckProbes.GUARD_READINESS_PAUSE);
            }
            read = records.read(name.name(), GuardLastRead.NONE);
            if (read.failure() instanceof GuardLogFailure.Unreachable unreachable) {
                throw unreachable.cause();
            }
            if (read.selfCheckSeen()) {
                log.debug(
                        "self-check probe record read back for {} after {} read(s)",
                        name.environmentKey(),
                        attempt + 1);
                return;
            }
        }
        String expectation = "the guard refused " + EgressSelfCheckProbes.DENIED_PROBE_HOST
                + " but no selfcheck record of the refusal was read back in "
                + EgressSelfCheckProbes.GUARD_READINESS_ATTEMPTS + " reads of its log";
        if (read != null && read.failure() instanceof GuardLogFailure.Refused refused) {
            throw new SelfCheckFailedException("denied-host", expectation + "; docker logs refused", refused.stderr());
        }
        throw new SelfCheckFailedException("denied-host", expectation);
    }
}
