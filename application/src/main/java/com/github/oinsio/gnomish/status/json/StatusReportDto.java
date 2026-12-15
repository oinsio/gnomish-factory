package com.github.oinsio.gnomish.status.json;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.github.oinsio.gnomish.executorcontract.usagewire.UsageSnapshotDto;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The JSON contract's top-level document (v1, spec.md): {@code version} (always
 * {@code 1}), {@code task}, {@code position}, {@code outcome},
 * {@code currentStage}, {@code totals}, {@code lastEscalation}, {@code
 * lastDecision}, {@code interruptedRoundDenials}. Every {@code null} field renders as JSON {@code
 * null} — see {@link StatusJson}; {@code interruptedRoundDenials} alone is omitted when empty, so a
 * task that holds none shows no section for them (additive under v1; FR19, UX6 of
 * fix-egress-denial-channel).
 *
 * <p>Implements FR11, M3 of add-manual-run; FR6 of make-run-headless; FR19, UX6 of
 * fix-egress-denial-channel.
 *
 * @param version the contract version; always {@code 1}
 * @param task the task's id and title
 * @param position where the task sits in its pipeline
 * @param outcome the terminal outcome of the run, or {@code null} mid-run
 * @param currentStage the current stage's attempt data, or {@code null} at {@code
 *     pipelineEnd}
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
        UsageSnapshotDto totals,
        @Nullable EscalationDto lastEscalation,
        @Nullable DecisionDto lastDecision,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<FindingDto> interruptedRoundDenials) {}
