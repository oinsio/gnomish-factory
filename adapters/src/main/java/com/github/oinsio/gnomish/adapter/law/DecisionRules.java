package com.github.oinsio.gnomish.adapter.law;

/**
 * The decision rules of one stage's arbiter, as frozen into the {@link PipelineLaw} at invocation
 * start (design D5 of add-decision-arbiter): the content of the {@code decisions:} section's
 * {@code rulesFile}, read once from the law source — the law commit of the factory-owned clone, or
 * the working-tree law root of a manual run — and never from the gnome's working copy.
 *
 * <p>A type of its own so the consult's prompt builder can take nothing else: the constructor is
 * package-private, so the only way to obtain a value is {@link PipelineLaw#decisionRules}, and a
 * working-copy read of the rules file cannot be handed to the consult in its place (the single-owner
 * row "The decision-rules entry of {@code PipelineLaw}"). The content is a {@code String} for the
 * reason {@link PipelineLaw.Content} states: the reader renders it as the consult's instruction.
 *
 * <p>Implements FR2, D5 of add-decision-arbiter.
 */
public final class DecisionRules {

    private final String text;

    /** @param text the frozen content of the rules file; never null */
    DecisionRules(String text) {
        this.text = text;
    }

    /**
     * The frozen rules content, the instruction the consult judges under.
     *
     * @return the content of the rules file as frozen at invocation start; never null
     */
    public String text() {
        return text;
    }
}
