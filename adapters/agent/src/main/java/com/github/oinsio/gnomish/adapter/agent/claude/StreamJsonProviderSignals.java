package com.github.oinsio.gnomish.adapter.agent.claude;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.oinsio.gnomish.DoNotMutate;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.time.Instant;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Reads the provider's typed signals off a bound {@link StreamJsonLine} (design D1 of
 * add-subscription-limit-gate): a {@code rate_limit_event} whose status is {@code rejected}
 * becomes an {@link AgentEvent.RateLimitRejectedEvent} of its own, every other rate-limit event is
 * skipped at DEBUG like any unrecognized line, and a line's top-level {@code error} category is
 * read for the event that carries it. Nothing here reads text for a time: the reset instant is the
 * event's epoch number or nothing (FR1).
 *
 * <p>Tolerant like the rest of the stream-json read (FR4 of add-agent-executor): a field of an
 * unexpected shape reads as absent. A reset instant that is not a whole number of seconds between
 * the epoch and {@link Instant#MAX} is unusable, so the event carries none — a hold without a time
 * rather than a wrong time.
 *
 * <p>Implements FR1, FR2, D1 of add-subscription-limit-gate.
 */
final class StreamJsonProviderSignals {

    /** The {@code rate_limit_info.status} of a limit that refused the round. */
    static final String REJECTED_STATUS = "rejected";

    private StreamJsonProviderSignals() {}

    // M4 documented exception, the same rationale as StreamJsonEventMapper.toEvent: the
    // EmptyObjectReturnValsMutator on `return StreamJsonEventMapper.skip(...)` leaves the skip()
    // call (and its DEBUG line) intact and only swaps the already-Optional.empty() return value for
    // an equal literal — no test can observe the difference. The decision itself lives in
    // isRejected, and the field reads in epochSecondsOf and textOf, all mutated and killed by
    // StreamJsonProviderSignalsSpec.
    @DoNotMutate
    static Optional<AgentEvent> toRateLimitEvent(StreamJsonLine wire, UntrustedText sessionId) {
        StreamJsonLine.RateLimitInfo info = wire.rate_limit_info();
        if (info == null || !isRejected(info)) {
            return StreamJsonEventMapper.skip(wire, "rate-limit event that rejected nothing");
        }
        return Optional.of(new AgentEvent.RateLimitRejectedEvent(
                sessionId, epochSecondsOf(info.resetsAt()), textOf(info.rateLimitType())));
    }

    /**
     * The line's top-level {@code error} category, when the CLI wrote it as text.
     *
     * @param wire the bound line
     * @return the category as the agent's untrusted text, or {@code null}
     */
    static @Nullable UntrustedText errorCategoryOf(StreamJsonLine wire) {
        return textOf(wire.error());
    }

    /** Whether the event's own status — never {@code overageStatus} beside it — is the rejection. */
    static boolean isRejected(StreamJsonLine.RateLimitInfo info) {
        JsonNode status = info.status();
        return status != null && REJECTED_STATUS.equals(status.textValue());
    }

    /**
     * A reset instant in epoch seconds, or {@code null} when the node is absent, not a number, not
     * whole, negative or past {@link Instant#MAX}.
     */
    static @Nullable Long epochSecondsOf(@Nullable JsonNode node) {
        if (node == null || !node.isNumber()) {
            return null;
        }
        long seconds;
        try {
            seconds = node.decimalValue().longValueExact();
        } catch (ArithmeticException notWhole) {
            return null;
        }
        return seconds < 0 || seconds > Instant.MAX.getEpochSecond() ? null : seconds;
    }

    /** A textual node as the agent's untrusted text, or {@code null} for any other shape. */
    static @Nullable UntrustedText textOf(@Nullable JsonNode node) {
        String text = node == null ? null : node.textValue();
        return text == null ? null : UntrustedText.agent(text);
    }
}
