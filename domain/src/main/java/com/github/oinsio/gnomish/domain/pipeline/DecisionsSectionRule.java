package com.github.oinsio.gnomish.domain.pipeline;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The catalog-free rule over a stage's {@code decisions:} section (FR1 of add-decision-arbiter): its
 * executor block is judged by the very rules a stage's and a {@code judge} check's block are — the
 * {@link StageMechanismRule}, located at {@code decisions.executor.*}, so a block without a model
 * gets the error a stage's block without one gets — and must resolve to an executor that serves role
 * {@code decision} ({@link ExecutorRoleRule}); the cap must be positive. A stage without the section
 * yields nothing.
 *
 * <p>What this rule does not judge: the block's reference to a declared executor ({@link
 * ExecutorReferenceRule}), a described program's roles (the describe preflight), the block's agent
 * settings (the agent's settings judge at load) and the {@code rulesFile} reference (the loader's
 * referenced-file check, which refuses a path escaping {@code .gnomish/}).
 *
 * <p>Errors are located {@link ConfigError}s on the stage manifest, appended mechanism first, then
 * role, then cap; nothing is thrown. Called by {@link StageSanityRule}, which owns the per-stage
 * error order.
 *
 * <p>Implements FR1 of add-decision-arbiter.
 */
final class DecisionsSectionRule {

    private DecisionsSectionRule() {}

    /**
     * Judges one stage's section.
     *
     * @param manifest the stage manifest path
     * @param section the stage's section, or {@code null} when it declares none
     * @param errors the caller's accumulator
     */
    static void validate(String manifest, @Nullable DecisionsSection section, List<ConfigError> errors) {
        if (section == null) {
            return;
        }
        StageMechanismRule.validate(manifest, DecisionsSection.EXECUTOR, section.executor(), errors);
        ExecutorRoleRule.validate(
                manifest, DecisionsSection.EXECUTOR, section.executor(), ExecutorRoleRule.UseSite.DECISIONS, errors);
        if (section.maxDecisions() < 1) {
            errors.add(new ConfigError(
                    manifest,
                    DecisionsSection.KEY + ".maxDecisions",
                    "non-positive maxDecisions %d; the cap on a stage's consults must be at least 1"
                            .formatted(section.maxDecisions())));
        }
    }
}
