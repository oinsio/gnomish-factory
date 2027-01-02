package com.github.oinsio.gnomish.domain.pipeline;

import java.util.OptionalInt;

/**
 * The two configured transition limits of a pipeline (glossary "Rule limit", "Task limit"; design
 * D6 of add-signal-transitions): how many signalled transitions one rule, and the task, may take
 * between two human acts. They are resolved like the attempt limit ({@link AutonomyLimits}): the
 * {@code config.yaml} value, else the default; a rule's own {@code limit} wins over the rule limit
 * ({@link #ruleLimitFor}).
 *
 * <p>Inert data like {@link AutonomyLimits}: that each resolved limit is at least 1 is judged at
 * load as a located {@link ConfigError}, never by a throwing constructor.
 *
 * <p>Implements FR7, NFR-C1 of add-signal-transitions.
 *
 * @param ruleLimit the limit of a rule that declares none of its own, from {@code
 *     autonomy.transitionRuleLimit}
 * @param taskLimit the limit of the task, from {@code autonomy.transitionTaskLimit}
 */
public record TransitionLimits(int ruleLimit, int taskLimit) {

    /** The rule limit when {@code config.yaml} declares none. */
    public static final int DEFAULT_RULE_LIMIT = 5;

    /** The task limit when {@code config.yaml} declares none. */
    public static final int DEFAULT_TASK_LIMIT = 15;

    /** The limits of a law that configures neither. */
    public static final TransitionLimits DEFAULTS = new TransitionLimits(DEFAULT_RULE_LIMIT, DEFAULT_TASK_LIMIT);

    /**
     * The limits {@code config.yaml} configures, each defaulted on its own when absent.
     *
     * @param ruleLimit the declared {@code autonomy.transitionRuleLimit}; empty when absent
     * @param taskLimit the declared {@code autonomy.transitionTaskLimit}; empty when absent
     */
    public static TransitionLimits resolve(OptionalInt ruleLimit, OptionalInt taskLimit) {
        return new TransitionLimits(ruleLimit.orElse(DEFAULT_RULE_LIMIT), taskLimit.orElse(DEFAULT_TASK_LIMIT));
    }

    /**
     * The resolved limit of {@code rule}: its own {@code limit} when it declares one, else {@link
     * #ruleLimit()}.
     */
    public int ruleLimitFor(TransitionRule rule) {
        return rule.limit().orElse(ruleLimit);
    }
}
