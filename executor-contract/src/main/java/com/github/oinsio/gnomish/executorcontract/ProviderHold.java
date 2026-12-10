package com.github.oinsio.gnomish.executorcontract;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * What a provider hold says about itself: the instant it ends and the model families it covers
 * (design D2 of add-subscription-limit-gate). It rides a {@code failed/infrastructure} {@link
 * ExecutorResult} whose reason is {@link InfrastructureReason#QUOTA} or {@link
 * InfrastructureReason#CREDIT}, unwrapped into the result's top-level fields {@code resumeAt} and
 * {@code modelScope}. A hold that names neither is no detail at all, and the result carries none.
 *
 * <p>{@code resumeAt} is the reset instant in whole seconds since the epoch, from 0 to {@link
 * #MAX_RESUME_AT_SECONDS}. {@code modelScope} is the wire form of the scope — the family words as
 * the executor wrote them, each a token of {@link #FAMILY_PATTERN}; an empty scope means every model.
 * Whether a scope covers a configured model id is answered in {@code :domain}, not here.
 *
 * <p>Implements FR3 of add-subscription-limit-gate.
 *
 * @param resumeAt the instant the hold ends, in epoch seconds, or {@code null} when not known
 * @param modelScope the model families the hold covers; empty for every model
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ProviderHold(
        @Nullable Long resumeAt,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> modelScope) {

    /** The last epoch second an {@link Instant} can hold. */
    public static final long MAX_RESUME_AT_SECONDS = Instant.MAX.getEpochSecond();

    /** The shape of one family word: a letter or digit, then up to 63 of letters, digits, {@code . _ -}. */
    public static final String FAMILY_PATTERN = "[A-Za-z0-9][A-Za-z0-9._-]{0,63}";

    /**
     * Refuses a hold naming neither a time nor a scope, a time outside 0 to {@link
     * #MAX_RESUME_AT_SECONDS}, and a family word outside {@link #FAMILY_PATTERN}.
     */
    public ProviderHold {
        modelScope = List.copyOf(modelScope);
        if (resumeAt == null && modelScope.isEmpty()) {
            throw new IllegalArgumentException("a provider hold names a resumeAt or a modelScope");
        }
        if (resumeAt != null && !ProviderHoldReading.usableResumeAt(resumeAt)) {
            throw new IllegalArgumentException(
                    "resumeAt is 0 to " + MAX_RESUME_AT_SECONDS + " epoch seconds, got " + resumeAt);
        }
        if (!ProviderHoldReading.usableScope(modelScope)) {
            throw new IllegalArgumentException("modelScope holds a word that is no family: " + modelScope);
        }
    }
}
