package com.github.oinsio.gnomish.adapter.agent.claude;

import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The field checks and copies of {@link AgentEvent}'s variants, one place for every variant's
 * compact constructor to call. Kept as explicit static methods rather than inline in a compact
 * constructor: PIT's record filter suppresses all mutations inside a record's canonical
 * constructor, which would silently exempt these validations from the 100% mutation gate. Moved
 * out of {@link AgentEvent} when the rate-limit variant joined it (task 3.1 of
 * add-subscription-limit-gate), so the hierarchy keeps only its variants.
 *
 * <p>Implements FR4, D3 of add-agent-executor.
 */
final class AgentEventFields {

    private AgentEventFields() {}

    /**
     * Fails fast on a blank {@code sessionId} shared by every variant: an event
     * with no session identity cannot be correlated to a round.
     */
    static UntrustedText requireNonBlank(UntrustedText value, String component) {
        if (value.isBlank()) {
            throw new IllegalArgumentException("AgentEvent." + component + " must not be blank");
        }
        return value;
    }

    /**
     * Defensively copies a raw wire object into an unmodifiable map, dropping the keys the CLI
     * reported as JSON {@code null} ({@code "fallback_credit": null} in Claude Code 2.1.x's
     * {@code usage}). {@link Map#copyOf} rejects null values, so copying such a line verbatim threw
     * on every round and failed it as an executor error. A null-valued key and an absent one read
     * the same to every consumer ({@code Map.get} returns null for both), so nothing is lost. A
     * null map stays null — the absent-vs-present signal {@link TokenUsageMapper} falls back on.
     */
    static @Nullable Map<String, Object> copyOfPresent(@Nullable Map<String, Object> wire) {
        if (wire == null) {
            return null;
        }
        Map<String, Object> present = new LinkedHashMap<>();
        wire.forEach((key, value) -> {
            if (value != null) {
                present.put(key, value);
            }
        });
        return Collections.unmodifiableMap(present);
    }

    /**
     * Fails fast on a null {@code result}: the CLI may report an empty string
     * but never omits the field entirely — a null here signals a mapping bug,
     * not wire data.
     */
    static UntrustedText requireNonNull(UntrustedText value, String component) {
        if (value == null) {
            throw new NullPointerException("AgentEvent." + component + " must not be null");
        }
        return value;
    }
}
