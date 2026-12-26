package com.github.oinsio.gnomish.adapter.git.state;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The {@code state.json} contract's root {@code transitions} field, mirroring the domain's {@link
 * com.github.oinsio.gnomish.domain.engine.TransitionCounts} (design D6, D7 of
 * add-signal-transitions): the count per rule and the task count since the last human act, the
 * lifetime total, and the visits the transitions since the last human act opened.
 *
 * <p>The visits are what the counts are rebuilt from; {@code perRule} and {@code task} are written
 * beside them so the file says the counts in words a reader of the branch can see, and {@link
 * StateJsonMapper} checks them against the visits on read: a mismatch is a malformed state file.
 *
 * <p>Written only when the task took a signalled transition in its life: absent in every document
 * written before the field existed and in every task with zero counts, and an absent field reads as
 * zero counts (NFR-R3 of add-signal-transitions).
 *
 * <p>Implements FR6, FR7, NFR-R3 of add-signal-transitions.
 *
 * @param perRule the count of each rule that fired since the last human act, in the order the rules
 *     first fired; {@code null} only when a document lacks it, which the mapper refuses
 * @param task the task count since the last human act
 * @param lifetime the lifetime total
 * @param sinceHumanAct the visits the transitions since the last human act opened, oldest first;
 *     {@code null} only when a document lacks it, which the mapper refuses
 */
public record StateTransitionsDto(
        @Nullable List<RuleCount> perRule,
        int task,
        int lifetime,
        @Nullable List<StateVisitDto> sinceHumanAct) {

    /**
     * The count of one rule since the last human act.
     *
     * @param stage the name of the stage that declares the rule
     * @param signal the name of the signal the rule answers
     * @param count the rule's count; at least one
     */
    public record RuleCount(
            @Nullable String stage, @Nullable String signal, int count) {}
}
