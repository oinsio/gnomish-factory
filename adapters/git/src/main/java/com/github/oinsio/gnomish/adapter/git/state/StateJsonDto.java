package com.github.oinsio.gnomish.adapter.git.state;

import com.fasterxml.jackson.annotation.JsonInclude;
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
 * <p>{@code egressCursor} is the one component with no domain counterpart: it is
 * environment bookkeeping the resuming instance hands back to its environment
 * (FR5 of fix-denial-report-attachment), not task state, so {@code
 * StateJsonMapper.fromDto} does not carry it into {@link
 * com.github.oinsio.gnomish.domain.engine.TaskState} — the resume path reads it
 * off this DTO directly. Additive under contract v1: absent in every document
 * written before the field existed, and {@code null} whenever the writing
 * environment had no denial source (host mode) or had not read one yet.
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
 * <p>Implements FR3, FR4 of add-git-workflow; FR5 of
 * fix-denial-report-attachment; FR13 of define-executor-contract; FR2, FR20 of
 * migrate-verify-to-executor-contract; FR6, NFR-C1 of add-decision-arbiter.
 *
 * @param version the state-file contract version, {@code 1}
 * @param position where the task sits in its pipeline
 * @param attemptsUsed quality failures burned in the current stage
 * @param attempts every executed round of the current stage, in order;
 *     possibly empty
 * @param totals the usage snapshot of the whole task, surviving stage advancement and resume
 *     (FR17 of define-executor-contract)
 * @param egressCursor the environment's denial read position at commit time, or
 *     {@code null} when there is none
 * @param executorVersions the task's executor version pin, executor name to describe version (FR13
 *     of define-executor-contract); always written, {@code null} only when read from a document
 *     written before the field existed, which reads as no pin
 * @param pendingPolls the open round's pending polls; {@code null} (omitted) when there is none
 * @param consultsUsed the current stage's recorded arbiter consults; omitted when zero
 */
public record StateJsonDto(
        int version,
        StatePositionDto position,
        int attemptsUsed,
        List<StateAttemptDto> attempts,
        UsageSnapshotDto totals,
        @Nullable EgressCursorDto egressCursor,
        @Nullable Map<String, String> executorVersions,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable List<StatePendingPollDto> pendingPolls,
        @JsonInclude(JsonInclude.Include.NON_DEFAULT) int consultsUsed) {}
