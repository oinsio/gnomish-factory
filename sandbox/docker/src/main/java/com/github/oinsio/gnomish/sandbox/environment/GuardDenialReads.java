package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The live denial read of one {@link EgressGuard} (design D5, D13 of fix-egress-denial-channel):
 * each read goes through {@link GuardRecords}, the one reader of a guard, and this class keeps
 * only what that owner hands back between two reads of the same guard, the last-read number per
 * guard start ({@link GuardLastRead}). The position lives in memory: a new box's guard starts
 * from {@link GuardLastRead#NONE}, so its source is read from its beginning (FR11).
 *
 * <p>Consecutive reads return disjoint slices, so a round asking at its close is told its own
 * denials and never an earlier round's; a record is identified by its guard start and sequence
 * number, so a recreated guard needs no reset — its records carry a start of their own. A failed
 * read leaves the numbers where they were, so nothing is lost to a transient docker outage.
 *
 * <p>It reads only the guard of the box its own environment created (design D12 of
 * harden-verification-integrity); a kept box's guard is read through {@link KeptBox#guardDenials}.
 * No read merges against recorded identities (design D10 of fix-egress-denial-channel): the guard
 * is new with its box, so its log holds no record of an earlier round; the merge by identity
 * belongs to the read of a kept guard ({@link KeptBoxSettlement}).
 *
 * <p>Implements FR4, FR11, NFR-R1 of fix-egress-denial-channel.
 */
final class GuardDenialReads {

    private static final Logger log = LoggerFactory.getLogger(GuardDenialReads.class);

    /** The bounded tail of one guard-log read, shared with the read of a kept guard ({@link KeptBox}). */
    static final int LOG_TAIL_LINES = GuardRecords.TAIL_LINES;

    private final GuardRecords records;
    private final BoxNameCell name;

    /** The last number read per guard start; written only in the locked phases of {@link #read()}. */
    private GuardLastRead lastRead = GuardLastRead.NONE;

    GuardDenialReads(DockerCli docker, BoxNameCell name) {
        this.records = new GuardRecords(docker);
        this.name = name;
    }

    /**
     * The findings recorded since the previous read — denials, loss markers and overflow findings
     * — with no position beside them (design D11 of fix-egress-denial-channel); see {@link
     * EgressGuard#readDenials()}.
     *
     * <p>Three phases (lock-scope.md, after CERT LCK09-J): {@link #beginRead} takes the numbers
     * under the monitor, the {@code docker logs} subprocess inside {@link GuardRecords#read} runs
     * with nothing held — it is bounded by {@code factory.docker-command-timeout}, five minutes by
     * default — and {@link #recordRead} retakes it to apply the answer.
     *
     * <p><b>No claim flag, and why</b> (lock-scope.md, items 3 and 5): the three-phase shape needs
     * one only where two callers could both start the unlocked work. They cannot here. A {@code
     * GuardDenialReads} belongs to one {@link EgressGuard}, which belongs to the {@code
     * ContainerEnvironments} of one environment key — one serve slot's lease — and the only caller
     * of {@link EgressGuard#readDenials()} is the round's own thread, at the two ends of the shared
     * round wrapper, {@code ProgramStageExecutor} (close, or the failure drain), one round at a
     * time. So the reads of one instance are serial, which is also why phase three needs no
     * revalidation: no other thread can have moved {@link #lastRead} between the phases. A second
     * reader would mean two overlapping reads over the same numbers, so a
     * caller added outside that thread adds the claim flag with itself.
     */
    List<Denial> read() {
        BoxName box = name.named().orElse(null);
        if (box == null) {
            // No materialize has named the box yet, so no guard exists to have denied anything
            // (design D12 of harden-verification-integrity).
            log.debug("no egress guard log to read for {}: the box is not created yet", name.environmentKey());
            return List.of();
        }
        GuardRecordRead read = records.read(box, beginRead());
        GuardLogFailure failure = read.failure();
        if (failure instanceof GuardLogFailure.Unreachable unreachable) {
            // The runtime outage classification (NFR-R1) applies to work the factory still owes;
            // a denial read is pure observability of work already finished, so an unreachable
            // daemon here is silence with the numbers left where they were — never a thrown round.
            log.warn(
                    OperatorEvent.GUARD_DENIAL_LOG_UNREADABLE.head() + "could not read egress guard log for {}",
                    name.environmentKey(),
                    unreachable.cause());
        } else if (failure instanceof GuardLogFailure.Refused refused) {
            log.warn(
                    OperatorEvent.GUARD_DENIAL_LOG_READ_FAILED.head() + "could not read egress guard log for {}: {}",
                    name.environmentKey(),
                    refused.stderr().forLog());
        }
        return recordRead(read);
    }

    /** Phase one: the numbers the read starts above. */
    private synchronized GuardLastRead beginRead() {
        return lastRead;
    }

    /**
     * Phase three: keeps the numbers after the read — a failed read hands back the ones it was
     * given — and returns the findings.
     */
    private synchronized List<Denial> recordRead(GuardRecordRead read) {
        lastRead = read.lastRead();
        return read.findings();
    }
}
