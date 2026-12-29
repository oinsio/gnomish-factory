package com.github.oinsio.gnomish.adapter.git.state;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The {@code state.json} contract's root {@code pendingSignal} field, mirroring the domain's {@link
 * com.github.oinsio.gnomish.domain.engine.PendingSignal} (design D12 of add-signal-transitions): the
 * {@code signal} a passing round of a {@code manual} stage gave and the {@code source} word of who
 * gave it, with the {@code findings} given with it, held at the gate until the approval follows it.
 *
 * <p>{@code signal} and {@code source} are {@code null} only when a document lacks them, which {@link
 * StatePendingSignalMapper} refuses.
 *
 * <p>Implements FR11, FR12 of add-signal-transitions.
 *
 * @param signal the name of the signal
 * @param source the word of who gave the signal
 * @param findings the findings the round gave with the signal, in the order written; {@code null}
 *     (omitted) when it gave none
 */
public record StatePendingSignalDto(
        @Nullable String signal,
        @Nullable String source,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable List<@Nullable StateSignalFindingDto> findings) {}
