package com.github.oinsio.gnomish.adapter.git.state;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

/**
 * One finding a round gave with its signal, as {@code state.json} records it on the visit the signal
 * opened, on the pending signal of a gate and on a refused signal, and {@code task.json} in the report
 * of a transition stopped for no progress, mirroring the domain's {@link
 * com.github.oinsio.gnomish.domain.engine.VerdictAnswer.Result} (design D7, D11, D12 of
 * add-signal-transitions). The texts are in the one finding shape of the document, {@link
 * StateFindingDto}, in full.
 *
 * <p>{@code level} and {@code finding} are {@code null} only when a document lacks them, which {@link
 * StateSignalFindingMapper} refuses.
 *
 * <p>Implements FR12, FR13, FR14 of add-signal-transitions.
 *
 * @param level the word of the finding's level: {@code none}, {@code note}, {@code warning} or {@code
 *     error}
 * @param finding the message, the location and the details
 * @param fingerprint what recognises the finding in a later answer; {@code null} (omitted) when it
 *     names no rule
 */
public record StateSignalFindingDto(
        @Nullable String level,
        @Nullable StateFindingDto finding,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String fingerprint) {}
