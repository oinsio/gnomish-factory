package com.github.oinsio.gnomish.adapter.git.state;

import org.jspecify.annotations.Nullable;

/**
 * The {@code state.json} contract's {@code reason} of a visit opened {@code signalled}, mirroring the
 * domain's {@link com.github.oinsio.gnomish.domain.engine.EntryReason} (design D7 of
 * add-signal-transitions): the rule the transition followed, by its {@code stage} and {@code
 * signal}, and the {@code source} word of who gave the signal ({@code stage}, {@code arbiter}, {@code
 * human}, the words of {@link com.github.oinsio.gnomish.domain.pipeline.SignalSource#wire()}).
 *
 * <p>Each field is {@code null} only when a document lacks it, which {@link StateJsonMapper} refuses.
 *
 * <p>Implements FR6 of add-signal-transitions.
 *
 * @param stage the name of the stage that declares the rule
 * @param signal the name of the signal the rule answers
 * @param source the word of who gave the signal
 */
public record StateEntryReasonDto(
        @Nullable String stage,
        @Nullable String signal,
        @Nullable String source) {}
