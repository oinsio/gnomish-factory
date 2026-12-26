package com.github.oinsio.gnomish.adapter.git.state;

import org.jspecify.annotations.Nullable;

/**
 * The {@code state.json} contract's root {@code pendingSignal} field, mirroring the domain's {@link
 * com.github.oinsio.gnomish.domain.engine.PendingSignal} (design D12 of add-signal-transitions): the
 * {@code signal} a passing round of a {@code manual} stage gave and the {@code source} word of who
 * gave it, held at the gate until the approval follows it.
 *
 * <p>Each field is {@code null} only when a document lacks it, which {@link StateJsonMapper} refuses.
 *
 * <p>Implements FR11 of add-signal-transitions.
 *
 * @param signal the name of the signal
 * @param source the word of who gave the signal
 */
public record StatePendingSignalDto(
        @Nullable String signal, @Nullable String source) {}
