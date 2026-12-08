package com.github.oinsio.gnomish.adapter.pipeline;

import org.jspecify.annotations.Nullable;

/**
 * The {@code decisions:} section of {@code stage.yaml} (FR1 of add-decision-arbiter): the arbiter's
 * executor block, the decision-rules file, the per-stage consult cap and the scope of the arbiter's
 * decisions (design D8, as amended 2026-12-07).
 *
 * <p>Wire shape:
 *
 * <pre>{@code
 * decisions:
 *   executor:
 *     type: agent-cli
 *     model: claude-opus-4-1
 *   rulesFile: stages/implement/decision-rules.md
 *   maxDecisions: 3
 *   scope: stage        # optional: task (the default) or stage
 * }</pre>
 *
 * <p>The block is the one wire record of an executor block, {@link ExecutorDto} — the one a stage
 * and a {@code judge} check declare — and the section has no {@code model} or {@code settings} of
 * its own, so either key beside the block is an unknown field of the section, located at {@code
 * decisions.<key>}. Every field is nullable at the wire level: a missing one is the structural tier's
 * or the mapper's located error, never a deserialization failure.
 *
 * <p>Implements FR1, FR9 of add-decision-arbiter.
 *
 * @param executor the arbiter's executor block, or {@code null} when omitted
 * @param rulesFile the decision-rules file relative to the {@code .gnomish/} root, or {@code null}
 * @param maxDecisions the consult cap, or {@code null} for the default
 * @param scope the scope token of the arbiter's decisions, or {@code null} for the default
 */
public record DecisionsDto(
        @Nullable ExecutorDto executor,
        @Nullable String rulesFile,
        @Nullable Integer maxDecisions,
        @Nullable String scope) {}
