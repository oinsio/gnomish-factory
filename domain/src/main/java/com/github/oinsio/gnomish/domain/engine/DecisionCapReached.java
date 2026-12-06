package com.github.oinsio.gnomish.domain.engine;

import java.util.List;

/**
 * Why a decision request reached a human without a consult although its stage declares an arbiter:
 * the stage had already recorded {@code maxDecisions} consults, so the engine wall refused another
 * (FR6, NFR-C1 of add-decision-arbiter; design D12). Carried by {@link
 * EscalationReport.DecisionNeeded#capReached()}, so a report can name the cap distinctly from "the
 * arbiter could not decide" and from "no arbiter configured" (UX2).
 *
 * <p>{@code decided} is the consult history the branch keeps durably for the stage: the decisions
 * the stage's arbiter authored, read from the task's decision records — a resumed run sees the same
 * history a live one does. A consult that could not decide left no record beyond its round's usage
 * and the human decision that followed it, so it is counted in the cap but not listed here.
 *
 * <p>Implements FR6, NFR-C1 of add-decision-arbiter.
 *
 * @param maxDecisions the stage's cap that was reached; at least one
 * @param decided the stage arbiter's recorded decisions, oldest first; copied, unmodifiable, possibly
 *     empty
 */
public record DecisionCapReached(int maxDecisions, List<Decision> decided) {

    public DecisionCapReached {
        maxDecisions = requirePositive(maxDecisions);
        decided = List.copyOf(decided);
    }

    /**
     * The cap report of {@code stage}: its history is every decision in {@code decisions} the stage's
     * arbiter, named {@code author}, recorded in that stage, in their recorded order.
     *
     * @param maxDecisions the stage's cap; at least one
     * @param decisions the task's decisions, chronological; never null
     * @param stage the stage whose cap was reached; never blank
     * @param author the registry name of the stage's consult executor; never blank
     * @return the report; never null
     */
    public static DecisionCapReached of(int maxDecisions, List<Decision> decisions, String stage, String author) {
        return new DecisionCapReached(
                maxDecisions,
                decisions.stream()
                        .filter(d -> stage.equals(d.stage()) && author.equals(d.author()))
                        .toList());
    }

    /**
     * Fails fast on a cap below one; a static method because PIT's record filter would exempt a guard
     * in the canonical constructor from the mutation gate.
     */
    private static int requirePositive(int value) {
        if (value < 1) {
            throw new IllegalArgumentException("DecisionCapReached.maxDecisions must be at least 1");
        }
        return value;
    }
}
