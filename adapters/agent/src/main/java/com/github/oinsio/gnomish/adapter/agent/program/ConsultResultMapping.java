package com.github.oinsio.gnomish.adapter.agent.program;

import com.github.oinsio.gnomish.domain.engine.ConsultOutcome;
import com.github.oinsio.gnomish.domain.engine.ExecutionResult;
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage;
import com.github.oinsio.gnomish.domain.engine.Stop;
import com.github.oinsio.gnomish.executorcontract.Answer;
import com.github.oinsio.gnomish.executorcontract.AnswerReading;
import com.github.oinsio.gnomish.executorcontract.ExecutorResult;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The one mapping of a consult's contract result onto the engine's {@link ConsultOutcome} (design
 * D2, D4 of add-decision-arbiter): a selector, not a generator. A consult decides only when its
 * result is {@code completed} with a {@code select} answer whose {@code chosen} is exactly one of the
 * request's option texts, compared as the one briefing renderer renders a text — the console exit,
 * {@link UntrustedText#forConsole()}, through which the options reach a prompt — and the decision
 * then carries the request's own option, never the arbiter's echo of it, with the answer's
 * rationale. A {@code failed/infrastructure} result is the consult's infrastructure failure ({@link
 * ConsultOutcome.CannotConsult}, NFR-R2). Every other result is cannot-decide with its reason: a
 * completed result with no answer, a malformed answer, an answer of another kind, a choice outside
 * the options or matching more than one of them, a {@code failed/quality} or {@code failed/limit}
 * result, and a {@code pending} one — a consult is one request and polls nothing.
 *
 * <p>The answer is read by the contract's one reading ({@link ProgramCompletedAnswer#readingOf}), a
 * failure classified and named by the one round mapping ({@link ProgramResultMapping#failed}), the
 * usage by {@link ProgramUsage}: this class only decides what the consult's answer means.
 *
 * <p>Implements FR4, NFR-R2, NFR-S1 of add-decision-arbiter.
 */
public final class ConsultResultMapping {

    /** The longest excerpt of an executor's text a factory-composed reason quotes. */
    private static final int EXCERPT_CHARS = 512;

    private ConsultResultMapping() {}

    /**
     * The consult outcome of {@code result}.
     *
     * @param executor the consult executor's registry name, for the reasons the factory composes;
     *     never blank
     * @param request the decision request the consult was asked; never null
     * @param result the contract result the consult produced; never null
     * @return the mapped outcome; never null
     */
    public static ConsultOutcome toConsult(String executor, Stop.DecisionNeeded request, ExecutorResult result) {
        ExecutorUsage usage = ProgramUsage.toEngine(result.usage());
        return switch (result.status()) {
            case COMPLETED -> completed(executor, request, ProgramCompletedAnswer.readingOf(result), usage);
            case FAILED -> failed(ProgramResultMapping.failed(executor, result), usage);
            case PENDING -> cannotDecide(executor, "answered pending, which a consult does not poll", usage);
        };
    }

    private static ConsultOutcome failed(ExecutionResult.Failed failure, ExecutorUsage usage) {
        return failure.failureClass() == ExecutionResult.FailureClass.INFRASTRUCTURE
                ? new ConsultOutcome.CannotConsult(failure.reason(), usage)
                : new ConsultOutcome.CannotDecide(failure.reason(), usage);
    }

    private static ConsultOutcome completed(
            String executor, Stop.DecisionNeeded request, @Nullable AnswerReading reading, ExecutorUsage usage) {
        return switch (reading) {
            case null -> cannotDecide(executor, "completed with no answer", usage);
            case AnswerReading.Malformed(var reason) ->
                cannotDecide(executor, "completed with a malformed answer: " + reason.excerpt(EXCERPT_CHARS), usage);
            case AnswerReading.Parsed(Answer.Select select) -> selected(executor, request, select, usage);
            case AnswerReading.Parsed(Answer.Verdict ignored) ->
                cannotDecide(executor, "answered a verdict where a decision was asked", usage);
            case AnswerReading.Parsed(Answer.DecisionRequest ignored) ->
                cannotDecide(executor, "asked a question where a decision was asked", usage);
        };
    }

    private static ConsultOutcome selected(
            String executor, Stop.DecisionNeeded request, Answer.Select select, ExecutorUsage usage) {
        String chosen = select.chosen().forConsole();
        List<UntrustedText> matches = request.options().stream()
                .filter(option -> option.forConsole().equals(chosen))
                .distinct()
                .toList();
        if (matches.size() == 1) {
            return new ConsultOutcome.Decided(matches.getFirst(), select.rationale(), usage);
        }
        String quoted = "'" + select.chosen().excerpt(EXCERPT_CHARS) + "'";
        return matches.isEmpty()
                ? cannotDecide(
                        executor, "chose " + quoted + ", which is none of the options the request offered", usage)
                : cannotDecide(
                        executor,
                        "chose " + quoted + ", which matches more than one option the request offered",
                        usage);
    }

    private static ConsultOutcome cannotDecide(String executor, String why, ExecutorUsage usage) {
        return new ConsultOutcome.CannotDecide(
                UntrustedText.factory("consult executor '" + executor + "' " + why), usage);
    }
}
