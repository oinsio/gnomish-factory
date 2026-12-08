package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;
import java.util.List;
import java.util.Optional;

/**
 * Why a decision request reached a human without a consult although its stage declares an arbiter:
 * the stage had already recorded {@code maxDecisions} consults, so the engine wall refused another
 * (FR6, NFR-C1 of add-decision-arbiter; design D12). Carried by {@link
 * EscalationReport.DecisionNeeded#capReached()}, so a report can name the cap distinctly from "the
 * arbiter could not decide" and from "no arbiter configured" (UX2).
 *
 * <p>{@code decided} is the consult history the branch keeps durably for the stage: the decisions
 * of the stage an arbiter wrote ({@link HumanAuthor#arbiterWrote}, design D9 as amended 2026-12-07),
 * read from the task's decision records — a resumed run sees the same
 * history a live one does. A consult that could not decide left no record beyond its round's usage
 * and the human decision that followed it, so it is counted in the cap but not listed here.
 *
 * <p>Implements FR6, NFR-C1 of add-decision-arbiter.
 *
 * @param maxDecisions the stage's cap that was reached; at least one
 * @param decided the arbiter decisions recorded in the stage, oldest first; copied, unmodifiable, possibly
 *     empty
 */
public record DecisionCapReached(int maxDecisions, List<Decision> decided) {

    public DecisionCapReached {
        maxDecisions = requirePositive(maxDecisions);
        decided = List.copyOf(decided);
    }

    /**
     * The cap report of {@code stage}: its history is every decision in {@code decisions} an arbiter
     * wrote in that stage, in their recorded order. A consult records its decision under the stage
     * whose round asked, so the stage filter keeps the stage's own arbiter's decisions; the author
     * is judged by the one predicate, never by the current law's arbiter name, so a renamed arbiter's
     * earlier decisions stay in the history (D9 as amended 2026-12-07 of add-decision-arbiter).
     *
     * @param maxDecisions the stage's cap; at least one
     * @param decisions the task's decisions, chronological; never null
     * @param stage the stage whose cap was reached; never blank
     * @return the report; never null
     */
    public static DecisionCapReached of(int maxDecisions, List<Decision> decisions, String stage) {
        return new DecisionCapReached(
                maxDecisions,
                decisions.stream()
                        .filter(d -> stage.equals(d.stage()) && HumanAuthor.arbiterWrote(d))
                        .toList());
    }

    /**
     * The engine wall's report (NFR-C1, D12 of add-decision-arbiter): the escalation of {@code request}
     * when {@code stage}'s arbiter has no consult left in {@code state}, its history the arbiter
     * decisions {@code context} records in the stage; empty for a stage with no arbiter or with budget
     * left. The one owner of the wall, read by the live route and the recorded resume alike.
     *
     * @param context the task context whose decisions form the history; never null
     * @param state the state whose consult count is judged; never null
     * @param stage the stage the request was raised in; never null
     * @param request the decision request; never null
     * @return the cap's report, or empty when a consult is still allowed; never null
     */
    static Optional<EscalationReport> report(
            TaskContext context, TaskState state, StageDefinition stage, Stop.DecisionNeeded request) {
        var decisions = stage.decisions();
        if (decisions == null || state.consultsUsed() < decisions.maxDecisions()) {
            return Optional.empty();
        }
        var cap = of(decisions.maxDecisions(), context.decisions(), stage.name());
        return Optional.of(new EscalationReport.DecisionNeeded(request.question(), request.options(), List.of(), cap));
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
