package com.github.oinsio.gnomish.domain.pipeline;

/**
 * A stage's {@code decisions:} section — the arbiter tier of the stage (glossary "Arbiter"): the
 * executor block a consult is sent to, the decision-rules file the consult judges under, and the
 * per-stage cap on consults. A stage that declares no section carries none ({@link
 * StageDefinition#decisions()} is {@code null}) and keeps the pre-arbiter behavior: every decision
 * round parks for a human.
 *
 * <p>The block is the one a stage and a {@code judge} check declare — the same type, mapped by the
 * one block mapping and judged by the same rules (design D12 of extract-agent-round-runner); the
 * section has no {@code model} or {@code settings} of its own. Inert data like {@link
 * StageDefinition}: that the block serves role {@code decision} and that the cap is positive is
 * {@link DecisionsSectionRule}'s concern, that {@code rulesFile} resolves inside {@code .gnomish/}
 * the loader's referenced-file check.
 *
 * <p>Implements FR1 of add-decision-arbiter.
 *
 * @param executor the executor block the consult is sent to, at {@link #EXECUTOR}
 * @param rulesFile the decision-rules file, relative to the {@code .gnomish/} root — a plain string,
 *     as {@link StageDefinition#instructionsRef()} is: the domain never touches the filesystem
 * @param maxDecisions the most consults the stage may make; {@link #DEFAULT_MAX_DECISIONS} when
 *     the manifest declares none
 */
public record DecisionsSection(StageDefinition.Executor executor, String rulesFile, int maxDecisions) {

    /** The section's key in {@code stage.yaml}, and the head of every location under it. */
    public static final String KEY = "decisions";

    /** The location of the section's executor block. */
    public static final String EXECUTOR = KEY + ".executor";

    /** The cap a section that declares no {@code maxDecisions} gets (Q1 of add-decision-arbiter). */
    public static final int DEFAULT_MAX_DECISIONS = 3;
}
