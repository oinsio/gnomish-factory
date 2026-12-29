package com.github.oinsio.gnomish.adapter.git.state;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The {@code state.json} contract's root {@code refusedTransition} field, mirroring the domain's {@link
 * com.github.oinsio.gnomish.domain.engine.RefusedSignal} (design D11 of add-signal-transitions): the
 * rule the refused transition would have followed, by its {@code stage} and {@code signal}, the {@code
 * source} word of who gave the signal, and the {@code findings} given with it.
 *
 * <p>{@code stage}, {@code signal} and {@code source} are {@code null} only when a document lacks them,
 * which {@link StateRefusedSignalMapper} refuses.
 *
 * <p>Implements FR7, FR9, NFR-R2 of add-signal-transitions.
 *
 * @param stage the name of the stage that declares the rule
 * @param signal the name of the signal the rule answers
 * @param source the word of who gave the signal
 * @param findings the findings the round gave with the signal, in the order written; {@code null}
 *     (omitted) when it gave none, and for every decision's signal
 */
public record StateRefusedSignalDto(
        @Nullable String stage,
        @Nullable String signal,
        @Nullable String source,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable List<@Nullable StateSignalFindingDto> findings) {}
