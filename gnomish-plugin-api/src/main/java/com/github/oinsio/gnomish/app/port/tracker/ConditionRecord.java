package com.github.oinsio.gnomish.app.port.tracker;

import com.github.oinsio.gnomish.DoNotMutate;
import com.github.oinsio.gnomish.domain.engine.ModelScope;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * The record of a condition task as written (design D5 of add-subscription-limit-gate): the
 * structural facts of one provider hold, which the factory hands {@code recordCondition} and an
 * adapter lists back unchanged. The port compares and judges none of it — the fold of one key's
 * records and the in-force rule are core policy (design D6, D10) — so every component is the value
 * the writer put there.
 *
 * <p>{@code reason} is the executor contract's reason token ({@code quota} or {@code credit}), kept
 * as the token rather than an enum of this module: the contract owns that vocabulary, the port only
 * carries it, and the reader maps the token back through the contract's own parse. A tracker is a
 * medium a human may edit, so the record read back is checked by the adapter's parse and an
 * unparseable one is listed as {@link ConditionReading.Unreadable}; no component ever reaches a
 * prompt, a command or a claim (NFR-S1).
 *
 * <p>{@code recordedBy} is the flattened {@link InstanceId#value()} form, as {@link
 * AbortRecord#instance()} is: an attributable label, not the composite.
 *
 * <p>Inert value data compared by content.
 *
 * <p>Implements FR5, FR11, FR16 of add-subscription-limit-gate.
 *
 * @param key the executor and account the hold belongs to; never null
 * @param reason the executor contract's reason token, {@code quota} or {@code credit}; never blank
 * @param scope the model families the hold covers; {@link ModelScope#ALL} for every model
 * @param resetsAt the instant the provider said the hold ends, or {@code null} when it named none
 * @param strikes the holds met after the condition's time had come, with no close between; never
 *     negative
 * @param recordedBy the instance that wrote this record; never blank
 * @param recordedAt when this record was written; never null
 */
public record ConditionRecord(
        ConditionKey key,
        String reason,
        ModelScope scope,
        @Nullable Instant resetsAt,
        int strikes,
        String recordedBy,
        Instant recordedAt) {

    public ConditionRecord {
        reason = requireNonBlank(reason, "reason");
        strikes = requireNonNegative(strikes);
        recordedBy = requireNonBlank(recordedBy, "recordedBy");
    }

    /**
     * The identity of the condition this record belongs to: its key and its model scope (design D20
     * of add-subscription-limit-gate). Records of one identity fold into one condition; records of
     * one key with different scopes are different conditions.
     *
     * @return the record's key and scope; never null
     */
    public ConditionIdentity identity() {
        return new ConditionIdentity(key, scope);
    }

    /**
     * Fails fast on a blank component. Kept as an explicit static method rather than inline in the
     * compact constructor: PIT's record filter suppresses all mutations inside a record's canonical
     * constructor, which would silently exempt this validation from the 100% mutation gate.
     *
     * <p>PIT documented exception (`testing.md`, "JVMTI redefinition limit"): mutating this static
     * method of a record crashes PIT's minion (RUN_ERROR with no test run; hcoles/pitest#1285, JDK
     * 17+), not a test gap. {@code ConditionValuesSpec} covers both blank components and the
     * accepted values at the ordinary test level.
     */
    @DoNotMutate
    private static String requireNonBlank(String value, String component) {
        if (value.isBlank()) {
            throw new IllegalArgumentException("ConditionRecord." + component + " must not be blank");
        }
        return value;
    }

    /**
     * Fails fast on a negative strike count; a static method for the reason {@link #requireNonBlank}
     * states, and exempt from mutation for the same JVMTI limit. {@code ConditionValuesSpec} pins the
     * boundary: zero is accepted, minus one refused.
     */
    @DoNotMutate
    private static int requireNonNegative(int strikes) {
        if (strikes < 0) {
            throw new IllegalArgumentException("ConditionRecord.strikes must not be negative, was " + strikes);
        }
        return strikes;
    }
}
