package com.github.oinsio.gnomish.domain.engine;

import java.util.List;

/**
 * {@link Advancement}'s answer to a signal given at a stage (design D6, D16 of
 * add-signal-transitions): the position the rule chooses, a refusal that names what stops
 * it, or no rule at all.
 *
 * <ul>
 *   <li>{@link Chosen}: the law holds a rule for the stage and the signal that allows the source,
 *       and neither a spent limit nor the no-progress exit stops it. The task moves to the rule's target in a visit opened {@code
 *       signalled} with the reason.
 *   <li>{@link Refused}: the rule holds, but the transition would exceed the rule's limit or the
 *       task's, or the rule keeps finding the same defect. The task stays at the stage (rows 14 and 18 of add-signal-transitions).
 *   <li>{@link NoRule}: the stage is not declared, declares no rule for the signal, or its rule
 *       does not allow the source. A stage's signal is then a malformed answer; a decision's
 *       signal leaves an ordinary decision.
 * </ul>
 *
 * <p>Inert data: only {@link Advancement} chooses, and every consumer switches over the three
 * answers.
 *
 * <p>Implements FR6, FR7, FR14 of add-signal-transitions.
 */
public sealed interface PositionChoice {

    /** What a {@link Refused} transition would exceed (glossary "Rule limit", "Task limit", "No-progress exit"). */
    enum Limit {
        /** The rule's own {@code limit}, or the configured rule limit when it declares none. */
        RULE,
        /** The configured task limit, over every rule. */
        TASK,
        /** The firings of one rule in a row that may carry the same blocking finding (design D10). */
        NO_PROGRESS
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
     * {@code value}. No progress is named before a spent limit, and the rule's limit before the task's.
     *
     * @param rule the rule that would have fired; never null
     * @param limit which limit stops it; never null
     * @param value the resolved value of that limit; for no progress the number of firings in a row
     * @param findings for no progress, the findings of the refused firing that repeat; empty for the two
     *     limits; copied, unmodifiable
     */
    record Refused(RuleRef rule, Limit limit, int value, List<VerdictAnswer.Result> findings)
            implements PositionChoice {

        public Refused {
            findings = List.copyOf(findings);
        }

        /** The refusal of a spent rule or task limit, which names no finding. */
        public Refused(RuleRef rule, Limit limit, int value) {
            this(rule, limit, value, List.of());
        }
    }

    /** No rule of the stage for the signal allows the source. */
    record NoRule() implements PositionChoice {}
}
