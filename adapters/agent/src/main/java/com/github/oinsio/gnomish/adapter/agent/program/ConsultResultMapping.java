package com.github.oinsio.gnomish.adapter.agent.program;

import com.github.oinsio.gnomish.domain.engine.ConsultOptions;
import com.github.oinsio.gnomish.domain.engine.ConsultOutcome;
import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.domain.engine.ExecutionResult;
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage;
import com.github.oinsio.gnomish.domain.engine.Stop;
import com.github.oinsio.gnomish.executorcontract.Answer;
import com.github.oinsio.gnomish.executorcontract.AnswerReading;
import com.github.oinsio.gnomish.executorcontract.ExecutorResult;
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason;
import com.github.oinsio.gnomish.executorcontract.Usage;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The one mapping of a consult's contract result onto the engine's {@link ConsultOutcome} (design
 * D2, D4 of add-decision-arbiter): a selector, not a generator. A consult decides only when its
 * result is {@code completed} with a {@code select} answer whose {@code chosen} names one of the
 * request's options. Which one it names is the list's own answer ({@link ConsultOptions#choiceOf}); this
 * class compares no text. The decision then carries the request's own option, never the arbiter's
 * echo of it, with the answer's rationale. A {@code failed/infrastructure} result is the consult's infrastructure failure ({@link
 * ConsultOutcome.CannotConsult}, NFR-R2), and so is a completed result whose answer the contract's
 * reader refuses as malformed: what the reader refuses is no result, reason {@code no-result}, on
 * every path — as an answer file the reader refuses already is ({@link AnswerOutcome#refused}) — so
 * the classification does not depend on whether the answer came in a file or inside the result
 * (design D4 as amended 2026-12-07). Every other result is cannot-decide with its reason: a
 * completed result with no answer, an answer of another kind, a choice outside the options or
 * matching more than one of them, a {@code failed/quality} or {@code failed/limit} result, and a
 * {@code pending} one — a consult is one request and polls nothing. A provider hold ({@code
 * failed/infrastructure} with the reason {@code quota} or {@code credit}) is no outcome of the consult:
 * the round mapping raises it as the run's {@code ProviderHoldRefusal}, which leaves this mapping as it
 * is, so no decision budget is spent and the task is not parked (design D3 of
 * add-subscription-limit-gate).
 *
 * <p>The answer is read by the contract's one reading ({@link ProgramCompletedAnswer#readingOf}), a
 * failure classified and named by the one round mapping ({@link ProgramResultMapping#failed}) — so a
 * cannot-consult's reason opens with its infrastructure reason's token, as a round's does (design
 * D13) — the usage by {@link ProgramUsage}: this class only decides what the consult's answer means.
 *
 * <p>The consult's egress denials ride every outcome as the caller collected them, beside the usage
 * (design D20 of fix-egress-denial-channel): this class classifies the answer and never reads them.
 *
 * <p>Implements FR4, FR11, FR12, NFR-R2, NFR-S1, M3 of add-decision-arbiter; FR4 of
 * add-subscription-limit-gate; FR20 of fix-egress-denial-channel; FR5, FR9 of add-signal-transitions.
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
     * @param earlierUsage the usage of the consult's earlier tries, oldest first, summed with the
     *     result's own by {@link ProgramUsage} (design D14); empty for a consult issued once; never
     *     null
     * @return the mapped outcome; never null
     */
    public static ConsultOutcome toConsult(
            String executor,
            Stop.DecisionNeeded request,
            ExecutorResult result,
            List<Usage> earlierUsage,
            List<Denial> denials) {
        ExecutorUsage usage = ProgramUsage.toEngine(result.usage(), earlierUsage);
        return switch (result.status()) {
            case COMPLETED -> completed(executor, request, result, usage, denials);
            case FAILED -> failed(ProgramResultMapping.failed(executor, result), usage, denials);
            case PENDING -> cannotDecide(executor, "answered pending, which a consult does not poll", usage, denials);
        };
    }

    private static ConsultOutcome failed(ExecutionResult.Failed failure, ExecutorUsage usage, List<Denial> denials) {
        return failure.failureClass() == ExecutionResult.FailureClass.INFRASTRUCTURE
                ? new ConsultOutcome.CannotConsult(failure.reason(), usage, denials)
                : new ConsultOutcome.CannotDecide(failure.reason(), usage, denials);
    }

    private static ConsultOutcome completed(
            String executor,
            Stop.DecisionNeeded request,
            ExecutorResult result,
            ExecutorUsage usage,
            List<Denial> denials) {
        @Nullable AnswerReading reading = ProgramCompletedAnswer.readingOf(result);
        return switch (reading) {
            case null -> cannotDecide(executor, "completed with no answer", usage, denials);
            case AnswerReading.Malformed(var reason) -> noResult(executor, reason, result, usage, denials);
            case AnswerReading.Parsed(Answer.Select select) -> selected(executor, request, select, usage, denials);
            case AnswerReading.Parsed(Answer.Verdict ignored) ->
                cannotDecide(executor, "answered a verdict where a decision was asked", usage, denials);
            case AnswerReading.Parsed(Answer.DecisionRequest ignored) ->
                cannotDecide(executor, "asked a question where a decision was asked", usage, denials);
            case AnswerReading.Parsed(Answer.Signal ignored) ->
                cannotDecide(executor, "gave a signal where a decision was asked", usage, denials);
        };
    }

    private static ConsultOutcome selected(
            String executor,
            Stop.DecisionNeeded request,
            Answer.Select select,
            ExecutorUsage usage,
            List<Denial> denials) {
        return switch (request.options().choiceOf(select.chosen())) {
            case ConsultOptions.Choice.Named(var option) ->
                new ConsultOutcome.Decided(option, select.rationale(), usage, denials);
            case ConsultOptions.Choice.NotOffered ignored ->
                cannotDecide(
                        executor, chose(select) + ", which is none of the options the request offered", usage, denials);
            case ConsultOptions.Choice.Ambiguous ignored ->
                cannotDecide(
                        executor,
                        chose(select) + ", which matches more than one option the request offered",
                        usage,
                        denials);
        };
    }

    private static String chose(Answer.Select select) {
        return "chose '" + select.chosen().excerpt(EXCERPT_CHARS) + "'";
    }

    /**
     * A malformed answer refused as no result: the factory's {@code failed/infrastructure} refusal of
     * the result ({@link ProgramFailures#discarded}), classified and named by the one round mapping,
     * so its reason opens with {@code no-result}, as a refused answer file's does.
     */
    private static ConsultOutcome noResult(
            String executor,
            UntrustedText malformed,
            ExecutorResult result,
            ExecutorUsage usage,
            List<Denial> denials) {
        ExecutorResult refused = ProgramFailures.discarded(
                ProgramFailures.Subject.PROGRAM,
                executor,
                InfrastructureReason.NO_RESULT,
                "completed with a malformed answer: " + malformed.excerpt(EXCERPT_CHARS),
                result);
        return failed(ProgramResultMapping.failed(executor, refused), usage, denials);
    }

    private static ConsultOutcome cannotDecide(String executor, String why, ExecutorUsage usage, List<Denial> denials) {
        return new ConsultOutcome.CannotDecide(
                UntrustedText.factory("consult executor '" + executor + "' " + why), usage, denials);
    }
}
