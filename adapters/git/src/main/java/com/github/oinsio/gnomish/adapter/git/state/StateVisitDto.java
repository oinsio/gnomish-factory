package com.github.oinsio.gnomish.adapter.git.state;

import org.jspecify.annotations.Nullable;

/**
 * The {@code state.json} contract's root {@code visit} field: the current stage visit's {@code
 * number} and the {@code openedBy} word of the event that began it, mirroring the domain's {@link
 * com.github.oinsio.gnomish.domain.engine.StageVisit} (design D3 of model-task-run-aggregate).
 * Additive under contract v1: absent in every document written before the field existed and in
 * every state that records no visit.
 *
 * <p>The words are written and read by {@link StateJsonMapper} alone (design D11): {@code started},
 * {@code advanced}, {@code approved}, {@code decided}, {@code resumed}.
 *
 * <p>Implements FR1 of model-task-run-aggregate.
 *
 * @param number the visit number, counted from 1
 * @param openedBy the word of the event that began the visit; {@code null} only when a document
 *     lacks it, which the mapper refuses
 */
public record StateVisitDto(int number, @Nullable String openedBy) {}
