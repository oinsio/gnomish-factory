package com.github.oinsio.gnomish.domain.engine;

/**
 * {@link Advancement}'s answer to a signal given at a stage (design D6, D16 of
 * add-signal-transitions): the position the rule chooses, a refusal that names the limit that
 * stops it, or no rule at all.
 *
 * <ul>
 *   <li>{@link Chosen}: the law holds a rule for the stage and the signal that allows the source,
 *       and neither limit is spent. The task moves to the rule's target in a visit opened {@code
 *       signalled} with the reason.
 *   <li>{@link Refused}: the rule holds, but the transition would exceed the rule's limit or the
 *       task's. The task stays at the stage (rows 14 and 18 of add-signal-transitions).
 *   <li>{@link NoRule}: the stage is not declared, declares no rule for the signal, or its rule
 *       does not allow the source. A stage's signal is then a malformed answer; a decision's
 *       signal leaves an ordinary decision.
 * </ul>
 *
 * <p>Inert data: only {@link Advancement} chooses, and every consumer switches over the three
 * answers.
 *
 * <p>Implements FR6, FR7 of add-signal-transitions.
 */
public sealed interface PositionChoice {

    /** The limit a {@link Refused} transition would exceed (glossary "Rule limit", "Task limit"). */
    enum Limit {
        /** The rule's own {@code limit}, or the configured rule limit when it declares none. */
        RULE,
        /** The configured task limit, over every rule. */
        TASK
    }

    /**
     * The transition is taken.
     *
     * @param position the rule's target stage; never null
     * @param reason the rule followed and who gave the signal, for the visit it opens; never null
     */
    record Chosen(Position.AtStage position, EntryReason reason) implements PositionChoice {}

    /**
     * The transition is not taken: one more would exceed {@code limit}, whose resolved value is
     * {@code value}. A rule limit is named when both are spent.
     *
     * @param rule the rule that would have fired; never null
     * @param limit which limit stops it; never null
     * @param value the resolved value of that limit
     */
    record Refused(RuleRef rule, Limit limit, int value) implements PositionChoice {}

    /** No rule of the stage for the signal allows the source. */
    record NoRule() implements PositionChoice {}
}
