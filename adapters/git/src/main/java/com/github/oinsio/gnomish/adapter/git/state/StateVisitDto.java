package com.github.oinsio.gnomish.adapter.git.state;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The {@code state.json} contract's root {@code visit} field: the current stage visit's {@code
 * number}, the {@code openedBy} word of the event that began it and, at a stage a signal sent the task to, its
 * {@code reason} and the {@code decision} that gave the signal, mirroring the domain's {@link com.github.oinsio.gnomish.domain.engine.StageVisit}
 * (design D3 of model-task-run-aggregate; D7, D13 of add-signal-transitions). The same shape is each
 * element of {@code transitions.sinceHumanAct} ({@link StateTransitionsDto}) and of the transitions a
 * stopped transition's report lists in {@code task.json} ({@link EscalationReportDto.TransitionStopped}).
 *
 * <p>The words are written and read by {@link StateJsonMapper} alone (design D11): {@code started},
 * {@code advanced}, {@code approved}, {@code decided}, {@code resumed}, {@code signalled}.
 *
 * <p>{@code reason} is written for a visit opened {@code signalled} and for a {@code resumed} or
 * {@code decided} one that keeps it. It is absent in every document written before the field existed
 * and at every stage no signal sent the task to, so such a visit writes the bytes it wrote before
 * (NFR-R3 of add-signal-transitions).
 *
 * <p>{@code decision} is written beside every {@code reason} whose source is {@code arbiter} or {@code
 * human}, and beside no other. A document that breaks either is refused.
 *
 * <p>{@code findings} is written for a visit a round's signal explains, when the round gave any (FR12,
 * FR13 of add-signal-transitions).
 *
 * <p>Implements FR1 of model-task-run-aggregate; FR6, FR12, NFR-R3 of add-signal-transitions.
 *
 * @param number the visit number, counted from 1
 * @param openedBy the word of the event that began the visit; {@code null} only when a document
 *     lacks it, which the mapper refuses
 * @param reason why the task stands at the stage, when a signal sent it there; {@code null} (omitted)
 *     otherwise
 * @param decision the number of the task's decision that gave the signal, counted from one; {@code
 *     null} (omitted) when no decision gave it
 * @param findings the findings the round gave with the signal, in the order written; {@code null}
 *     (omitted) when there are none
 */
public record StateVisitDto(
        int number,
        @Nullable String openedBy,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable StateEntryReasonDto reason,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Integer decision,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable List<@Nullable StateSignalFindingDto> findings) {}
