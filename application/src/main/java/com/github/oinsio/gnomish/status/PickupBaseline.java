package com.github.oinsio.gnomish.status;

import com.github.oinsio.gnomish.domain.engine.UsageSnapshot;

/**
 * The task's usage snapshot a pickup's first engine run started from (glossary "Pickup"; design
 * D2, D4 of fix-untruthful-operator-reports): the {@code before} of {@code UsageFold.since}, whose
 * {@code after} is the task's totals at the pickup's terminal result. It is a type of its own, not
 * a bare {@link UsageSnapshot}, so a factory that takes both the baseline and the task's totals
 * cannot be handed the two transposed (D4).
 *
 * <p>A pickup in which no engine ran has spent nothing: its baseline is the task's totals at the
 * result itself, so the difference is empty ({@link #noEngineRun}, D2).
 *
 * <p>Inert value data compared by content.
 *
 * <p>Implements FR5 of fix-untruthful-operator-reports.
 *
 * @param totals the task's totals the pickup's first engine run started from; never null
 */
public record PickupBaseline(UsageSnapshot totals) {

    /**
     * The baseline of a pickup in which no engine ran: the task's totals at the result, so the
     * pickup's usage is the empty difference (D2: before equals after).
     *
     * <p>Implements FR5 of fix-untruthful-operator-reports.
     *
     * @param taskTotals the task's totals at the pickup's terminal result; never null
     * @return a baseline equal to {@code taskTotals}; never null
     */
    public static PickupBaseline noEngineRun(UsageSnapshot taskTotals) {
        return new PickupBaseline(taskTotals);
    }
}
