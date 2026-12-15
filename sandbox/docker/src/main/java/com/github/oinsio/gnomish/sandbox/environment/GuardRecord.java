package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.domain.engine.Finding;
import java.util.Arrays;
import java.util.Optional;

/**
 * One record the egress guard's addon wrote on its record stream (design D3 of
 * fix-egress-denial-channel): one whole JSON line whose envelope names the guard start that wrote
 * it ({@link #start()}, 32 lower-case hex digits minted when the addon loads) and the sequence
 * number that start assigned ({@link #seq()}, from 1), then the fields of its {@link Type}.
 *
 * <p>The pair {@code (start, seq)} is the record's identity (design D4): a restarted guard
 * container numbers from one again under the same container id, so the start id is what keeps two
 * starts' records apart.
 *
 * <p>The one parse of a line is {@link GuardRecordParse#parse}; nothing else turns guard output
 * into a record.
 *
 * <p>Kept in sync with {@link GuardAddon}: the record envelope the addon's {@code _emit} writes
 * ({@code gnomish}, {@code v}, {@code start}, {@code seq}, {@code type}) and each type's own fields
 * — {@code deny} with {@code kind} ({@code connect}, {@code http}, {@code error}), {@code host},
 * {@code port} and, for {@code http}, {@code method} and {@code path}; {@code selfcheck} with
 * {@code host}; {@code overflow} with {@code suppressed} — are exactly what {@link Type} and
 * {@link GuardRecordParse} read. The addon is Python run in the guard container, so the two share
 * no code; {@code GuardRecordWireIdentitySpec} drives the addon's own emitter for every type and
 * kind and reads each line back to the same fields (design D12 of fix-egress-denial-channel).
 *
 * <p>Implements FR2, NFR-S1 of fix-egress-denial-channel.
 */
sealed interface GuardRecord permits GuardRecord.Deny, GuardRecord.SelfCheck, GuardRecord.Overflow {

    /** The id of the guard start that wrote this record; 32 lower-case hex digits. */
    String start();

    /** The sequence number the start assigned this record; positive. */
    long seq();

    /**
     * A denied request, already in the finding shape the task report carries: host and port, and
     * for plain HTTP the method and the path cut at its query (FR2, NFR-S1).
     */
    record Deny(String start, long seq, Finding finding) implements GuardRecord {}

    /**
     * The first denial of the self-check's probe destination in a start (design D6): it becomes no
     * finding, and its presence is what the self-check reads back.
     *
     * @param host the denied host the addon named, capped
     */
    record SelfCheck(String start, long seq, String host) implements GuardRecord {}

    /**
     * The addon's running count of denials it suppressed beyond its cap (design D7), written at
     * doubling counts.
     *
     * @param suppressed the count so far; positive
     */
    record Overflow(String start, long seq, long suppressed) implements GuardRecord {}

    /** The record types and their wire tokens, the {@code type} field of the envelope (design D3). */
    enum Type {
        DENY("deny"),
        SELF_CHECK("selfcheck"),
        OVERFLOW("overflow");

        private final String wire;

        Type(String wire) {
            this.wire = wire;
        }

        /** The token the addon writes for this type. */
        String wire() {
            return wire;
        }

        /**
         * The type a token names; empty for a token this reader does not know, so a record of a
         * type a newer addon writes is dropped and counted rather than misread (FR2).
         */
        static Optional<Type> fromWire(String token) {
            return Arrays.stream(values()).filter(t -> t.wire.equals(token)).findFirst();
        }
    }
}
