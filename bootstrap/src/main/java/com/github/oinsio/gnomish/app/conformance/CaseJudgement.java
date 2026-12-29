package com.github.oinsio.gnomish.app.conformance;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.oinsio.gnomish.executorcontract.Answer;
import com.github.oinsio.gnomish.executorcontract.AnswerReading;
import com.github.oinsio.gnomish.executorcontract.ExecutorRequest;
import com.github.oinsio.gnomish.executorcontract.ExecutorResult;
import com.github.oinsio.gnomish.executorcontract.Role;
import com.github.oinsio.gnomish.executorcontract.Status;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * How the conformance kit judges the answer to a {@link CaseRequest} (FR12, FR24 of
 * define-executor-contract): a breach of a schema file first, whatever the factory's lenient reader
 * made of the document, then the status, then what the role requires of a {@code completed} answer:
 * for {@code transform} no answer, a question or a signal, a verdict for {@code verdict}, for {@code
 * decision} either one of the offered options or a question offering two or more. A request that
 * offers signals asks for one of them, and {@link SignalCase} says which answer it takes. Each answer
 * is read through the contract's own typed reading ({@link Answer#read}).
 *
 * <p>Implements FR3, FR12, FR24 of define-executor-contract; FR5, FR17 of add-signal-transitions.
 */
@NullMarked
final class CaseJudgement {

    /** The most characters of a candidate's own text a detail quotes. */
    static final int REASON_CAP_CHARS = 300;

    private CaseJudgement() {}

    /**
     * The verdict on {@code result}, the answer to {@code request}.
     *
     * @param request what the kit asked; never null
     * @param result what the candidate answered; never null
     * @param breaches the schema breaches of the run's documents; never null
     * @return the case's verdict; never null
     */
    static CaseVerdict judge(ExecutorRequest request, ExecutorResult result, List<WireBreach> breaches) {
        if (!breaches.isEmpty()) {
            return new CaseVerdict.Failed(breaches.getFirst().detail());
        }
        return switch (result.status()) {
            case FAILED -> new CaseVerdict.Failed("answered " + outcome(result));
            case PENDING -> new CaseVerdict.Failed("answered pending to a request that asked for no pending run");
            case COMPLETED -> completed(request, result.answer());
        };
    }

    /**
     * Why a case failed whose executor threw from {@code operation}: the mirror interface reports
     * every outcome as a result, never as an exception ({@code Executor}). Only the exception's class
     * is named — its message is the executor's own text, which no report line quotes.
     *
     * @param operation the mirror interface's method, as {@code Executor.start}; never blank
     * @param thrown what it threw; never null
     * @return the detail; never blank
     */
    static String threw(String operation, RuntimeException thrown) {
        return "the executor threw " + thrown.getClass().getName() + " from " + operation
                + " where the contract asks for a result";
    }

    /**
     * What {@code result} answered, as a report line names it: its status, and for {@code failed} its
     * class and reason.
     *
     * @param result the answer; never null
     * @return the words; never blank
     */
    static String outcome(ExecutorResult result) {
        if (result.status() != Status.FAILED) {
            return result.status().wire();
        }
        return "failed/" + Objects.requireNonNull(result.failureClass()).wire() + ": " + reason(result);
    }

    private static CaseVerdict completed(ExecutorRequest request, @Nullable JsonNode written) {
        Role role = request.role();
        boolean signalAsked = !request.roleInputs().signals().isEmpty();
        if (written == null) {
            if (signalAsked) {
                return SignalCase.unanswered();
            }
            return role == Role.TRANSFORM
                    ? new CaseVerdict.Passed()
                    : new CaseVerdict.Failed("completed with no answer, although role " + role.wire() + " needs one");
        }
        return switch (Answer.read(written, UntrustedText::subprocess)) {
            case AnswerReading.Malformed malformed ->
                new CaseVerdict.Failed(
                        "answered a malformed answer: " + malformed.reason().excerpt(REASON_CAP_CHARS));
            case AnswerReading.Parsed parsed ->
                signalAsked ? SignalCase.answered(parsed.answer()) : answered(request, parsed.answer());
        };
    }

    private static CaseVerdict answered(ExecutorRequest request, Answer answer) {
        Role role = request.role();
        return switch (answer) {
            case Answer.Verdict ignored -> taken(role == Role.VERDICT, answer, role);
            case Answer.Select select ->
                role == Role.DECISION
                        ? chosen(select.chosen(), request.roleInputs().options())
                        : taken(false, answer, role);
            case Answer.DecisionRequest ignored -> taken(role == Role.TRANSFORM || role == Role.DECISION, answer, role);
            case Answer.Signal ignored -> taken(role == Role.TRANSFORM, answer, role);
        };
    }

    /** Passes an answer of a kind {@code role} takes; fails any other, naming what was done and what was asked. */
    private static CaseVerdict taken(boolean takes, Answer answer, Role role) {
        return takes
                ? new CaseVerdict.Passed()
                : new CaseVerdict.Failed(done(answer) + " where " + asked(role) + " was asked");
    }

    /** What a candidate that gave {@code answer} did, as a report line names it. */
    static String done(Answer answer) {
        return switch (answer) {
            case Answer.Verdict ignored -> "answered a verdict";
            case Answer.Select ignored -> "answered a choice";
            case Answer.DecisionRequest ignored -> "asked a question";
            case Answer.Signal ignored -> "gave a signal";
        };
    }

    private static String asked(Role role) {
        return switch (role) {
            case TRANSFORM -> "a change";
            case VERDICT -> "a verdict";
            case DECISION -> "a decision";
            case EFFECT -> "an effect";
        };
    }

    private static CaseVerdict chosen(UntrustedText chosen, List<String> options) {
        return offered(chosen, options)
                ? new CaseVerdict.Passed()
                : new CaseVerdict.Failed("chose '" + chosen.excerpt(REASON_CAP_CHARS)
                        + "', which is none of the options the request offered");
    }

    /** Whether {@code chosen} is exactly one of {@code options}, compared without the text leaving its carrier. */
    static boolean offered(UntrustedText chosen, List<String> options) {
        return options.stream().anyMatch(option -> option.length() == chosen.length() && chosen.contains(option));
    }

    private static String reason(ExecutorResult result) {
        UntrustedText reason = result.reason();
        return reason == null ? "no reason given" : reason.excerpt(REASON_CAP_CHARS);
    }
}
