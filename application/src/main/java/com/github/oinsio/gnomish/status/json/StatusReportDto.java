package com.github.oinsio.gnomish.status.json;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.github.oinsio.gnomish.executorcontract.usagewire.UsageSnapshotDto;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The JSON contract's top-level document (v1, spec.md): {@code version} (always
 * {@code 1}), {@code task}, {@code position}, {@code outcome},
 * {@code currentStage}, {@code law}, {@code transitions}, {@code pendingSignal}, {@code totals}, {@code lastEscalation}, {@code
 * lastDecision}, {@code interruptedRoundDenials}. Every {@code null} field renders as JSON {@code
 * null} — see {@link StatusJson} — but the four sections added under v1, each omitted when the task
 * has nothing to show in it: {@code law}, {@code transitions} and {@code pendingSignal} (FR16 of
 * add-signal-transitions) and {@code interruptedRoundDenials} (FR19, UX6 of
 * fix-egress-denial-channel).
 *
 * <p>Implements FR11, M3 of add-manual-run; FR6 of make-run-headless; FR19, UX6 of
 * fix-egress-denial-channel; FR16, UX4 of add-signal-transitions.
 *
 * @param version the contract version; always {@code 1}
 * @param task the task's id and title
 * @param position where the task sits in its pipeline
 * @param outcome the terminal outcome of the run, or {@code null} mid-run
 * @param currentStage the current stage's attempt data, or {@code null} at {@code
 *     pipelineEnd}
 * @param law which law the limits and the approval's stage were read from, or why none was read;
 *     omitted when neither {@code transitions} nor {@code pendingSignal} is in the document
 * @param transitions the transition counts against the limits of {@code law};
 *     omitted when the task took no transition in its life
 * @param pendingSignal the signal the task's gate holds and where an approval leads; omitted when
 *     none is recorded
 * @param totals the usage snapshot of the whole task, in the one usage wire vocabulary
 * @param lastEscalation the most recent escalation report, or {@code null} when
 *     none occurred
 * @param lastDecision the most recent human decision, or {@code null} when none
 *     were recorded
 * @param interruptedRoundDenials the denials of rounds that were not finished, as the task's record
 *     holds them, in the finding shape (no identity); omitted from the document when empty
 */
public record StatusReportDto(
        int version,
        TaskDto task,
        PositionDto position,
        @Nullable OutcomeDto outcome,
        @Nullable CurrentStageDto currentStage,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable LawDto law,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable TransitionsDto transitions,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable PendingSignalDto pendingSignal,
        UsageSnapshotDto totals,
        @Nullable EscalationDto lastEscalation,
        @Nullable DecisionDto lastDecision,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<FindingDto> interruptedRoundDenials) {}
