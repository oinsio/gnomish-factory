package com.github.oinsio.gnomish.domain.engine;

import java.util.List;
import java.util.OptionalInt;

/**
 * The one reading of what a stage is told about its entry (design D13 as amended, D16 of
 * add-signal-transitions): the current {@link StageVisit}'s reason and findings, joined with the task's
 * decision that gave its signal.
 *
 * <p>The decision is taken by the number the visit records, from the task's full decision list. It is
 * never searched for by its signal, because a decision whose signal a limit refused stands in the same
 * list with the same signal. It is never taken through the scope filter of {@link DecisionsInScope},
 * because a decision of the scope {@code stage} belongs to the stage the task left and would not reach
 * the stage it opened. Whether a later decision overruled it is {@link DecisionsInScope#supersededBy}'s
 * answer.
 *
 * <p>Implements FR12 of add-signal-transitions.
 */
final class EntryReading {

    private EntryReading() {}

    /**
     * What the rounds of {@code visit} are told about why the task stands at their stage.
     *
     * @param context the task's context, whose full decision list the visit's number counts in; never
     *     null
     * @param visit the task's current visit; never null
     * @return the explanation; never null
     * @throws IllegalStateException when the visit records a number the task's list has no decision for,
     *     which no writer of the factory leaves
     */
    static EntryExplanation of(TaskContext context, StageVisit visit) {
        return visit.reason()
                .<EntryExplanation>map(
                        reason -> new EntryExplanation.BySignal(reason, decisionOf(context, visit), visit.findings()))
                .orElseGet(() -> new EntryExplanation.NoReason());
    }

    private static EntryDecision decisionOf(TaskContext context, StageVisit visit) {
        OptionalInt recorded = visit.decision();
        if (recorded.isEmpty()) {
            return new EntryDecision.NotGiven();
        }
        int number = recorded.getAsInt();
        List<Decision> all = context.decisions();
        if (number > all.size()) {
            throw new IllegalStateException("visit " + visit.number() + " of task " + context.taskId()
                    + " names decision #" + number + " as the one that gave its signal, but the task records "
                    + all.size() + " decision(s)");
        }
        Integer overruledBy = DecisionsInScope.supersededBy(all).get(number);
        return overruledBy == null
                ? new EntryDecision.Standing(number, all.get(number - 1))
                : new EntryDecision.Overruled(number, overruledBy);
    }
}
