package com.github.oinsio.gnomish.adapter.git.state;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.github.oinsio.gnomish.domain.branch.EnvelopePaths;
import com.github.oinsio.gnomish.executorcontract.usagewire.UsageSnapshotDto;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The {@code state.json} v1 contract's top-level shape (design D3), written
 * only by the git {@code AttemptPersistence}: {@code version}, {@code
 * position}, {@code attemptsUsed}, {@code attempts[]}, and the cumulative
 * {@code totals} — mirrors the domain's {@link
 * com.github.oinsio.gnomish.domain.engine.TaskState} 1:1 so this DTO round-trips
 * fully back into the domain.
 *
 * <p>{@code attempts} covers only the current stage and resets on advancement;
 * earlier rounds remain reachable only in the file's git history (design D4,
 * FR14).
 *
 * <p>No component carries a denial read position (FR10 of fix-egress-denial-channel, design
 * D10): a document written before that change may carry the read-position field, which
 * the reader ignores as any unknown field ({@link TaskStateJson#mapper()}), and the next rewrite
 * drops it.
 *
 * <p>{@code pendingPolls} is the open round's list of pending polls, one element per pending
 * check, each naming its round by attempt and token ({@link StatePendingPollDto}; design D20 as
 * amended 2026-11-12, D21 of migrate-verify-to-executor-contract). Additive under contract v1 and
 * written only when the list is not empty: absent in every document written before the field
 * existed and in every state with no pending poll, and an absent array reads as an empty list.
 *
 * <p>{@code consultsUsed} is the current stage's recorded arbiter consults (FR6, NFR-C1, D12 of
 * add-decision-arbiter). Additive under contract v1 and written only when not zero: absent in every
 * document written before the field existed and in every stage no arbiter was consulted in, and an
 * absent field reads as zero.
 *
 * <p>{@code visit} is the current stage visit ({@link StateVisitDto}; design D3 of
 * model-task-run-aggregate). Required since version 2, which records the visit: a document without
 * it is refused while it is bound, with a {@link MalformedStateFileException} naming the document and
 * the field, never read as a state that records none (FR4 of model-task-run-aggregate).
 *
 * <p>{@code transitions} is the task's transition counts ({@link StateTransitionsDto}) and {@code
 * pendingSignal} the signal recorded at a gate ({@link StatePendingSignalDto}; design D7, D12 of
 * add-signal-transitions). Both additive and written only when present: absent in every document
 * written before the fields existed, in every task that took no signalled transition and in every
 * state with no pending signal, so such a state writes the bytes it wrote before (NFR-R3); an absent
 * {@code transitions} reads as zero counts, an absent {@code pendingSignal} as none. {@code
 * refusedTransition} is additive in the same way ({@link StateRefusedSignalDto}): the commit that records
 * a signal, a round's or a decision's, writes it when the signal's transition was refused, so a pickup
 * before the park raises the same stop (design D11, FR7 of add-signal-transitions).
 *
 * <p>Implements FR3, FR4 of add-git-workflow; FR13 of define-executor-contract; FR2, FR20 of
 * migrate-verify-to-executor-contract; FR6, NFR-C1 of add-decision-arbiter; FR10 of
 * fix-egress-denial-channel; FR1, FR4 of model-task-run-aggregate; FR6, FR11, NFR-R3 of
 * add-signal-transitions.
 *
 * @param version the task branch format's version, {@code 2} (design D3 of model-task-run-aggregate)
 * @param position where the task sits in its pipeline
 * @param attemptsUsed quality failures burned in the current stage
 * @param attempts every executed round of the current stage, in order;
 *     possibly empty
 * @param totals the usage snapshot of the whole task, surviving stage advancement and resume
 *     (FR17 of define-executor-contract)
 * @param executorVersions the task's executor version pin, executor name to describe version (FR13
 *     of define-executor-contract); always written, {@code null} only when read from a document
 *     written before the field existed, which reads as no pin
 * @param pendingPolls the open round's pending polls; {@code null} (omitted) when there is none
 * @param consultsUsed the current stage's recorded arbiter consults; omitted when zero
 * @param visit the current stage visit; required
 * @param transitions the task's transition counts; {@code null} (omitted) when the task took no
 *     signalled transition in its life
 * @param pendingSignal the signal recorded at the gate; {@code null} (omitted) when none is
 * @param refusedTransition the signal whose transition was refused, with its findings, until the
 *     next recorded round or the next visit; {@code null} (omitted) when there is none
 */
public record StateJsonDto(
        int version,
        StatePositionDto position,
        int attemptsUsed,
        List<StateAttemptDto> attempts,
        UsageSnapshotDto totals,
        @Nullable Map<String, String> executorVersions,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable List<StatePendingPollDto> pendingPolls,
        @JsonInclude(JsonInclude.Include.NON_DEFAULT) int consultsUsed,
        StateVisitDto visit,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable StateTransitionsDto transitions,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable StatePendingSignalDto pendingSignal,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable StateRefusedSignalDto refusedTransition) {

    /**
     * Refuses a document with no visit: the binder hands the absent field over as {@code null},
     * which no version 2 document carries.
     *
     * @throws MalformedStateFileException if {@code visit} is absent
     */
    public StateJsonDto {
        if (visit == null) {
            throw new MalformedStateFileException(EnvelopePaths.STATE_FILE, "visit is missing");
        }
    }
}
