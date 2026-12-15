package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.domain.engine.DenialIdentity;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import com.github.oinsio.gnomish.untrustedtext.UntrustedParser;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The one read of one box's guard (design D13 of fix-egress-denial-channel): runs {@code docker
 * logs --tail} of the guard container, parses its standard-error half — the record stream, which
 * only the addon writes (design D1) — and answers a {@link GuardRecordRead}. The standard-output
 * half is the guard process's own output and is never parsed, so a line of it cannot become a
 * record whatever it holds (NFR-S1).
 *
 * <p>The read needs only the Docker CLI and a box name: no running box (the log of a stopped
 * guard is read from the host), no network, no claim. It holds no state; the position is the
 * caller's {@link GuardLastRead}, handed in and handed back (design D5), so one instance serves
 * every consumer.
 *
 * <p>Loss is counted from the writer's numbering only: a record above its start's last-read
 * number, when not exactly one above, is one loss marker with the difference as its count (FR4);
 * nothing is inferred from the size of the read. The cap is the addon's (design D7): the reader
 * holds no count limit, and keeps the largest {@code suppressed} it read per start for one
 * overflow finding. Every line of the stream that is not a record is counted for the read's one
 * aggregate line (NFR-O1). A loss marker and an overflow finding each also write one coded WARN
 * line here (NFR-O2), so every consumer of a read shares them and none writes its own.
 *
 * <p>Implements FR4, FR7, FR8, NFR-O1, NFR-O2, NFR-R1 of fix-egress-denial-channel.
 */
@UntrustedParser
final class GuardRecords {

    /** The bounded tail of one guard-log read, counted by the daemon over both streams (D2). */
    static final int TAIL_LINES = 1000;

    private static final Logger log = LoggerFactory.getLogger(GuardRecords.class);

    private final DockerCli docker;

    GuardRecords(DockerCli docker) {
        this.docker = docker;
    }

    /**
     * Reads the records of {@code box}'s guard above {@code lastRead}. An unreachable daemon and a
     * refused command fail nothing (NFR-R1): they answer nothing found and the caller's position with the
     * cause, which the consumer logs at its own level.
     *
     * @param box the box whose guard is read
     * @param lastRead the last numbers the caller read from this guard; {@link GuardLastRead#NONE}
     *     to read it from its beginning
     * @return what the read found, with the numbers to hand to the next read
     */
    GuardRecordRead read(BoxName box, GuardLastRead lastRead) {
        DockerResult logs;
        try {
            logs = docker.run(GuardCommands.guardLogs(box, TAIL_LINES));
        } catch (DockerUnavailableException e) {
            // throwable-not-subject: the cause travels on the answer; its consumer logs it.
            return unread(lastRead, new GuardLogFailure.Unreachable(e));
        }
        if (!logs.ok()) {
            return unread(lastRead, new GuardLogFailure.Refused(logs.stderr()));
        }
        // @UntrustedParser warrant (design D3, D11 of type-untrusted-text): the record stream becomes
        //     records through GuardRecordParse — capped findings, a start id held to 32 hex digits and
        //     sequence numbers; no line reaches a reader as raw text.
        return parse(box.environmentKey(), logs.stderr().forParsing(), lastRead);
    }

    /**
     * The degraded answer of a read that could not run (NFR-R1): nothing found, and the position
     * the caller held, so nothing is skipped by the next read.
     */
    private static GuardRecordRead unread(GuardLastRead lastRead, GuardLogFailure failure) {
        return new GuardRecordRead(List.of(), List.of(), List.of(), false, lastRead, failure);
    }

    private static GuardRecordRead parse(String key, String stream, GuardLastRead lastRead) {
        var drops = new GuardDenialDrops();
        Map<String, Long> last = new HashMap<>(lastRead.numbers());
        Map<String, Long> suppressed = new LinkedHashMap<>();
        List<Denial> denials = new ArrayList<>();
        List<Denial> losses = new ArrayList<>();
        boolean selfCheckSeen = false;
        for (String line : stream.lines().toList()) {
            if (line.isEmpty()) {
                continue;
            }
            Optional<GuardRecord> parsed = GuardRecordParse.parse(line);
            if (parsed.isEmpty()) {
                drops.notRecord();
                continue;
            }
            GuardRecord record = parsed.get();
            long previous = last.getOrDefault(record.start(), 0L);
            if (record.seq() <= previous) {
                continue;
            }
            if (record.seq() != previous + 1) {
                losses.add(lost(key, record.start(), previous, record.seq()));
            }
            last.put(record.start(), record.seq());
            switch (record) {
                case GuardRecord.Deny deny ->
                    denials.add(
                            new Denial(deny.finding(), new DenialIdentity(deny.start(), Long.toString(deny.seq()))));
                case GuardRecord.SelfCheck selfCheck -> selfCheckSeen = true;
                case GuardRecord.Overflow overflow ->
                    suppressed.merge(overflow.start(), overflow.suppressed(), Math::max);
            }
        }
        drops.report(key);
        List<Denial> overflows = suppressed.entrySet().stream()
                .map(e -> capReached(key, e.getKey(), e.getValue()))
                .toList();
        return new GuardRecordRead(denials, losses, overflows, selfCheckSeen, new GuardLastRead(last), null);
    }

    /** One gap's loss marker and its one coded line (design D5; FR4, NFR-O2). */
    private static Denial lost(String key, String start, long after, long at) {
        log.warn(
                OperatorEvent.GUARD_DENIAL_RECORDS_LOST.head()
                        + "{} egress denial record(s) of the guard of {} were not read (guard start {}, after"
                        + " record {}, before record {}); a loss marker on the findings stands for them",
                at - after - 1,
                key,
                start,
                after,
                at);
        return DenialLossMarker.recordsLost(key, start, after, at);
    }

    /** One start's overflow finding and its one coded line (design D7; FR8, NFR-O2). */
    private static Denial capReached(String key, String start, long suppressed) {
        log.warn(
                OperatorEvent.GUARD_DENIAL_CAP_REACHED.head()
                        + "the guard of {} reached its denial cap (guard start {}): at least {} further"
                        + " denial(s) were refused without a record and are not listed in the findings",
                key,
                start,
                suppressed);
        return DenialLossMarker.suppressed(key, start, suppressed);
    }
}
