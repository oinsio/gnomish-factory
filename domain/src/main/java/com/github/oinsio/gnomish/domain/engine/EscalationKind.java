package com.github.oinsio.gnomish.domain.engine;

/**
 * The one owner of the word each {@link EscalationReport} kind is written with: the {@code type}
 * of the status document's {@code lastEscalation} and of the state file's escalation report, and
 * the kind the run's summary and closing line name (design D7 of fix-untruthful-operator-reports,
 * as amended). The kind has one word in every document and line the factory writes, so an
 * operator reading the four for one task reads one name.
 *
 * <p>The state file is a persisted format: a word, once written, is never renamed, since a branch
 * written before the rename must still be read. A change that must rename a kind adds the old word
 * as a read alias of the state file first.
 *
 * <p>The words are {@code public static final} constants, not only the result of {@link
 * #word(EscalationReport)}, because the DTOs' {@code @JsonSubTypes.Type} names must be
 * compile-time constants. {@link EscalationReport} keeps its "no rendering method" contract: the
 * word is read here, by an exhaustive switch over the sealed interface, so a new kind fails to
 * compile until it has a word.
 *
 * <p>Implements FR8, FR9 of fix-untruthful-operator-reports; FR7 of add-signal-transitions.
 */
public final class EscalationKind {

    /** The word of {@link EscalationReport.AttemptsExhausted}. */
    public static final String ATTEMPTS_EXHAUSTED = "attemptsExhausted";

    /** The word of {@link EscalationReport.DecisionNeeded}. */
    public static final String DECISION_NEEDED = "decisionNeeded";

    /** The word of {@link EscalationReport.CannotVerify}. */
    public static final String CANNOT_VERIFY = "cannotVerify";

    /** The word of {@link EscalationReport.PipelineMismatch}. */
    public static final String PIPELINE_MISMATCH = "pipelineMismatch";

    /** The word of {@link EscalationReport.CannotExecute}. */
    public static final String CANNOT_EXECUTE = "cannotExecute";

    /** The word of {@link EscalationReport.BudgetExhausted}. */
    public static final String BUDGET_EXHAUSTED = "budgetExhausted";

    /** The word of {@link EscalationReport.TransitionStopped}. */
    public static final String TRANSITION_STOPPED = "transitionStopped";

    private EscalationKind() {}

    /**
     * The word {@code report}'s kind is written with.
     *
     * @param report the escalation; never null
     * @return one of the seven constants of this class; never null
     */
    public static String word(EscalationReport report) {
        return switch (report) {
            case EscalationReport.AttemptsExhausted _ -> ATTEMPTS_EXHAUSTED;
            case EscalationReport.DecisionNeeded _ -> DECISION_NEEDED;
            case EscalationReport.CannotVerify _ -> CANNOT_VERIFY;
            case EscalationReport.PipelineMismatch _ -> PIPELINE_MISMATCH;
            case EscalationReport.CannotExecute _ -> CANNOT_EXECUTE;
            case EscalationReport.BudgetExhausted _ -> BUDGET_EXHAUSTED;
            case EscalationReport.TransitionStopped _ -> TRANSITION_STOPPED;
        };
    }
}
