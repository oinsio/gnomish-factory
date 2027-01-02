package com.github.oinsio.gnomish.adapter.agent.program;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.oinsio.gnomish.app.port.check.SarifResultReading;
import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.domain.engine.ExecutionResult;
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage;
import com.github.oinsio.gnomish.domain.engine.ToolTrace;
import com.github.oinsio.gnomish.domain.engine.VerdictAnswer;
import com.github.oinsio.gnomish.executorcontract.Answer;
import com.github.oinsio.gnomish.executorcontract.AnswerReading;
import com.github.oinsio.gnomish.executorcontract.ExecutorContractJson;
import com.github.oinsio.gnomish.executorcontract.ExecutorResult;
import com.github.oinsio.gnomish.executorcontract.Role;
import com.github.oinsio.gnomish.executorcontract.SarifRun;
import com.github.oinsio.gnomish.executorcontract.Status;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * What a {@code completed} contract result becomes for the role it was requested in (design D18 of
 * migrate-verify-to-executor-contract; FR3, FR6 of define-executor-contract), one part of {@link
 * ProgramResultMapping}. A {@code transform} round takes no answer, a decision request or a
 * signal, whose name crosses as the executor's text for the engine to ask the law about; a {@code
 * verdict} round takes a verdict, which crosses as an {@link ExecutionResult.VerdictReply} — each
 * SARIF result and the run URL read by the one {@link SarifResultReading} (design D23) — and a malformed verdict answer as a {@link
 * VerdictAnswer.Malformed} reply, which the derivation resolves as cannot-verify. A malformed answer
 * of a transform round, a well-formed answer of a kind the role does not take, and a verdict round
 * that completed with no answer are each {@code failed/infrastructure} naming it (FR6: never a pass).
 *
 * <p>{@link #refusal} is the one judgement of that acceptance: the mapping refuses by it, and the
 * round's close ({@link ProgramResultMapping#closeOf}) is decided by it from the contract result
 * before the mapping (design D22, human decision 2026-11-12), so the two cannot disagree.
 *
 * <p>Implements FR3, FR6 of define-executor-contract; FR1, FR5, FR6, FR19 of
 * migrate-verify-to-executor-contract; FR17 of add-subscription-limit-gate; FR5 of
 * add-signal-transitions.
 */
final class ProgramCompletedAnswer {

    private static final String OTHER_KIND_FOR_VERDICT = "an answer of a kind a verdict run does not take";
    private static final String OTHER_KIND_FOR_TRANSFORM = "an answer of a kind a transform run does not take";

    private ProgramCompletedAnswer() {}

    /** The engine's result of a completed round: its answer by role, or the refusal naming it. */
    static ExecutionResult toEngine(
            String executor,
            Role role,
            ExecutorResult result,
            ExecutorUsage usage,
            ToolTrace trace,
            List<Denial> denials) {
        @Nullable AnswerReading reading = readingOf(result);
        @Nullable String why = refusal(role, reading);
        if (why != null) {
            return refused(executor, why, usage, trace, denials);
        }
        return switch (reading) {
            case null -> ExecutionResult.completed(usage, trace, denials);
            case AnswerReading.Malformed(var reason) ->
                completed(new ExecutionResult.VerdictReply(new VerdictAnswer.Malformed(reason)), usage, trace, denials);
            case AnswerReading.Parsed(Answer.Verdict answer) ->
                completed(
                        new ExecutionResult.VerdictReply(
                                new VerdictAnswer.Sarif(results(answer.runs()), SarifResultReading.runUrl(answer))),
                        usage,
                        trace,
                        denials);
            case AnswerReading.Parsed(Answer.DecisionRequest request) ->
                ExecutionResult.decisionNeeded(request.question(), request.options(), usage, trace, denials);
            case AnswerReading.Parsed(Answer.Signal signal) ->
                completed(
                        new ExecutionResult.SignalReply(signal.name(), results(signal.findings())),
                        usage,
                        trace,
                        denials);
            case AnswerReading.Parsed(Answer.Select ignored) ->
                throw new IllegalStateException("no " + role.wire() + " run takes a choice, so it was refused above");
        };
    }

    /** The contract's one reading of the result's answer, or {@code null} when it gave none. */
    static @Nullable AnswerReading readingOf(ExecutorResult result) {
        return result.answer() == null ? null : Answer.read(result.answer(), UntrustedText::subprocess);
    }

    /**
     * The answer of a {@code completed} result a pickup of the round's snapshot must find, as the
     * round's answer file states it (design D13 of add-subscription-limit-gate; FR5, NFR-R1 of
     * add-signal-transitions). A decision request is restated without the continuation key no reader
     * takes, so an agent round's document is the one its result already carries ({@code
     * AnswerOutcome.keyless}) and a program's states the same question and options. A signal is stated
     * as the contract writes it. Any other result has none and gives {@code null}: it is not completed,
     * or its answer is absent, malformed or of another kind.
     */
    static @Nullable JsonNode answerFileOf(ExecutorResult result) {
        if (result.status() != Status.COMPLETED) {
            return null;
        }
        return switch (readingOf(result)) {
            case null -> null;
            case AnswerReading.Malformed ignored -> null;
            case AnswerReading.Parsed(Answer.DecisionRequest asked) ->
                ExecutorContractJson.answerTree(new Answer.DecisionRequest(asked.question(), asked.options(), null));
            case AnswerReading.Parsed(Answer.Signal signal) -> ExecutorContractJson.answerTree(signal);
            case AnswerReading.Parsed(Answer.Verdict ignored) -> null;
            case AnswerReading.Parsed(Answer.Select ignored) -> null;
        };
    }

    /**
     * Why a completed result is refused for its role, or {@code null} when the role takes its answer:
     * a verdict round takes a verdict or a malformed verdict answer and nothing else, a transform round
     * no answer, a decision request or a signal (FR6: a refused answer is never a pass).
     */
    static @Nullable String refusal(Role role, ExecutorResult result) {
        return refusal(role, readingOf(result));
    }

    private static @Nullable String refusal(Role role, @Nullable AnswerReading reading) {
        return role == Role.VERDICT ? verdictRefusal(reading) : transformRefusal(reading);
    }

    private static @Nullable String verdictRefusal(@Nullable AnswerReading reading) {
        return switch (reading) {
            case null -> "no answer";
            case AnswerReading.Malformed ignored -> null;
            case AnswerReading.Parsed(Answer.Verdict ignored) -> null;
            case AnswerReading.Parsed(Answer.Select ignored) -> OTHER_KIND_FOR_VERDICT;
            case AnswerReading.Parsed(Answer.DecisionRequest ignored) -> OTHER_KIND_FOR_VERDICT;
            case AnswerReading.Parsed(Answer.Signal ignored) -> OTHER_KIND_FOR_VERDICT;
        };
    }

    private static @Nullable String transformRefusal(@Nullable AnswerReading reading) {
        return switch (reading) {
            case null -> null;
            case AnswerReading.Malformed(var reason) -> "a malformed answer: " + reason.excerpt(512);
            case AnswerReading.Parsed(Answer.DecisionRequest ignored) -> null;
            case AnswerReading.Parsed(Answer.Signal ignored) -> null;
            case AnswerReading.Parsed(Answer.Verdict ignored) -> OTHER_KIND_FOR_TRANSFORM;
            case AnswerReading.Parsed(Answer.Select ignored) -> OTHER_KIND_FOR_TRANSFORM;
        };
    }

    private static ExecutionResult completed(
            ExecutionResult.Answer answer, ExecutorUsage usage, ToolTrace trace, List<Denial> denials) {
        return new ExecutionResult(new ExecutionResult.Completed(), answer, usage, trace, denials);
    }

    private static List<VerdictAnswer.Result> results(List<SarifRun> runs) {
        List<VerdictAnswer.Result> results = new ArrayList<>();
        for (SarifRun run : runs) {
            run.results().forEach(result -> results.add(SarifResultReading.toDomain(result)));
        }
        return results;
    }

    private static ExecutionResult refused(
            String executor, String why, ExecutorUsage usage, ToolTrace trace, List<Denial> denials) {
        var failed = new ExecutionResult.Failed(
                ExecutionResult.FailureClass.INFRASTRUCTURE,
                UntrustedText.factory("program executor '" + executor + "' completed with " + why),
                List.of(),
                null);
        return new ExecutionResult(failed, null, usage, trace, denials);
    }
}
