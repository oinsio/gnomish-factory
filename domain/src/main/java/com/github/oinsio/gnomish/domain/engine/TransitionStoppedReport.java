package com.github.oinsio.gnomish.domain.engine;

/**
 * Builds the {@link EscalationReport.TransitionStopped} report of a refused transition (design D6,
 * D11 of add-signal-transitions): the rule, what {@link Advancement#positionOn} refused it
 * by with the findings that repeat, and the transitions the state took since the last human act. A static factory outside the
 * record, since PIT cannot mutate a record's methods reliably (hcoles/pitest#1285).
 *
 * <p>The counts read are the state's own: a refusal is judged against them for the stage and the
 * arbiter, and a human's signal, judged after the reset of its act, is never refused by a limit of
 * at least one.
 *
 * <p>Implements FR7, FR14 of add-signal-transitions.
 */
public final class TransitionStoppedReport {

    private TransitionStoppedReport() {}

    /**
     * The report of {@code refused} for a task in {@code state}.
     *
     * @param refused the refusal {@link Advancement#positionOn} answered; never null
     * @param state the state the refused transition would have left; never null
     * @return the report naming the rule, the reason with its value and findings, and the transitions since the
     *     last human act; never null
     */
    public static EscalationReport.TransitionStopped of(PositionChoice.Refused refused, TaskState state) {
        return new EscalationReport.TransitionStopped(
                refused.rule(),
                reasonOf(refused.limit()),
                refused.value(),
                state.transitions().sinceHumanAct(),
                refused.findings());
    }

    private static EscalationReport.TransitionStopped.Reason reasonOf(PositionChoice.Limit limit) {
        return switch (limit) {
            case RULE -> EscalationReport.TransitionStopped.Reason.RULE_LIMIT;
            case TASK -> EscalationReport.TransitionStopped.Reason.TASK_LIMIT;
            case NO_PROGRESS -> EscalationReport.TransitionStopped.Reason.NO_PROGRESS;
        };
    }
}
