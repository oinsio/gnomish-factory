package com.github.oinsio.gnomish.adapter.git.state;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

/**
 * The {@code state.json} contract's root {@code visit} field: the current stage visit's {@code
 * number}, the {@code openedBy} word of the event that began it and, for a visit a signal opened, its
 * {@code reason}, mirroring the domain's {@link com.github.oinsio.gnomish.domain.engine.StageVisit}
 * (design D3 of model-task-run-aggregate; D7 of add-signal-transitions). The same shape is each
 * element of {@code transitions.sinceHumanAct} ({@link StateTransitionsDto}).
 *
 * <p>The words are written and read by {@link StateJsonMapper} alone (design D11): {@code started},
 * {@code advanced}, {@code approved}, {@code decided}, {@code resumed}, {@code signalled}.
 *
 * <p>{@code reason} is written only for a visit opened {@code signalled}: absent in every document
 * written before the field existed and in every visit no signal opened, so such a visit writes the
 * bytes it wrote before (NFR-R3 of add-signal-transitions).
 *
 * <p>Implements FR1 of model-task-run-aggregate; FR6, NFR-R3 of add-signal-transitions.
 *
 * @param number the visit number, counted from 1
 * @param openedBy the word of the event that began the visit; {@code null} only when a document
 *     lacks it, which the mapper refuses
 * @param reason why a signal opened the visit; {@code null} (omitted) for every other visit
 */
public record StateVisitDto(
        int number,
        @Nullable String openedBy,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable StateEntryReasonDto reason) {}
