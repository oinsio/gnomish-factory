package com.github.oinsio.gnomish.adapter.git.state;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The {@code task.json} contract's {@code decisions[]} entry: {@code body},
 * {@code author}, {@code stage}, {@code at} — mirrors the domain's {@link
 * com.github.oinsio.gnomish.domain.engine.Decision} field-for-field (FR3) — and, for a decision
 * that answers a decision request, the {@code question} and {@code options} it answers (FR9 of
 * extract-agent-round-runner). Both are omitted when absent, so an entry written before they existed
 * is written back unchanged.
 *
 * <p>The decision's {@code scope} (design D8 of add-decision-arbiter, as amended 2026-12-07) is the
 * {@link com.github.oinsio.gnomish.domain.engine.DecisionScope} wire token of a scope other than the
 * default, and is omitted for a task-scoped decision: absent reads as task, so a task-scoped entry
 * keeps the bytes of the contract before the field existed and is written back unchanged.
 *
 * <p>The decision's {@code supersedes} (design D8 of add-decision-arbiter, second amendment of
 * 2026-12-07) is the number of the earlier record it overrules — that record's position in the
 * document's {@code decisions[]}, counted from one — and is omitted when it overrules none: absent
 * reads as none, so an entry that overrules nothing keeps the bytes of the contract before the field.
 *
 * <p>Implements FR3, FR4 of add-git-workflow; FR9, NFR-R2 of extract-agent-round-runner; FR9 of
 * add-decision-arbiter.
 *
 * @param body the free-text decision message, carried verbatim
 * @param author who made the decision, or {@code null} if unattributed
 * @param stage the stage the decision pertains to, or {@code null} if unscoped
 * @param at ISO-8601 UTC instant the decision was recorded, or {@code null} if
 *     unknown
 * @param question the question of the decision request this decision answers, or {@code null}
 *     when it answers none
 * @param options that request's options, or {@code null} when it answers none
 * @param lawOptions the options the law added to that request, or {@code null} when it added none and in
 *     an entry written before the field existed
 * @param scope the decision scope's wire token, or {@code null} for a task-scoped decision and in an
 *     entry written before the field existed; a token the reader does not know reads as task
 * @param supersedes the number of the earlier record this decision overrules, counted from one, or
 *     {@code null} when it overrules none and in an entry written before the field existed; a number
 *     naming no earlier record reads as none
 * @param signal the signal the decision gave, or {@code null} when it gave none and in an entry written
 *     before the field existed (FR9, FR10 of add-signal-transitions)
 */
public record TaskDecisionDto(
        String body,
        @Nullable String author,
        @Nullable String stage,
        @Nullable String at,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String question,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable List<String> options,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable List<StateLawOptionDto> lawOptions,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String scope,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Integer supersedes,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String signal) {}
