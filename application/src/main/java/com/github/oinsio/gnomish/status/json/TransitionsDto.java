package com.github.oinsio.gnomish.status.json;

import java.util.List;

/**
 * The JSON contract's top-level {@code transitions}: the counts since the last human act against
 * the limits of the law the document names in {@code law}, and the lifetime total (design D21 of
 * add-signal-transitions). Additive under contract v1, omitted when the lifetime total is zero.
 *
 * <p>Implements FR16, UX4 of add-signal-transitions.
 *
 * @param rules every counted rule, in the order the rules first fired; possibly empty
 * @param task the task count and its limit
 * @param lifetime the transitions of the task's life
 */
public record TransitionsDto(List<RuleCount> rules, TaskCount task, int lifetime) {

    /**
     * One counted rule.
     *
     * @param stage the name of the stage that declares the rule
     * @param signal the name of the signal the rule answers
     * @param count the transitions it took since the last human act
     * @param limit its limit
     */
    public record RuleCount(String stage, String signal, int count, LimitDto limit) {}

    /**
     * The count over every rule.
     *
     * @param count the transitions since the last human act
     * @param limit the task limit
     */
    public record TaskCount(int count, LimitDto limit) {}
}
