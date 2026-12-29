package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.Optional;

/**
 * The one mapping from an executor result's status to attempt accounting and escalation (FR7 of
 * define-executor-contract; stage-engine "One failure-class mapping"; design D4, D10):
 *
 * <table>
 *   <caption>status → accounting</caption>
 *   <tr><th>status</th><th>accounting</th></tr>
 *   <tr><td>{@code completed}, no answer</td><td>{@link AttemptAccounting.Proceed}</td></tr>
 *   <tr><td>{@code completed} + {@code decision-request}</td><td>{@link AttemptAccounting.EndStage}
 *       {@code DECISION_NEEDED}</td></tr>
 *   <tr><td>{@code completed} + a signal the stage may give</td><td>{@link AttemptAccounting.Proceed}
 *       with the signal</td></tr>
 *   <tr><td>{@code completed} + any other signal</td><td>{@link AttemptAccounting.BurnAttempt}, from
 *       {@link SignalAdmission}</td></tr>
 *   <tr><td>{@code failed/quality}</td><td>{@link AttemptAccounting.BurnAttempt}</td></tr>
 *   <tr><td>{@code failed/infrastructure}</td><td>{@link AttemptAccounting.Escalate}
 *       {@code CannotExecute}</td></tr>
 *   <tr><td>{@code failed/limit}</td><td>{@link AttemptAccounting.EndStage}
 *       {@code BUDGET_EXHAUSTED}</td></tr>
 *   <tr><td>{@code pending}, executor declaring no {@code poll}</td><td>{@link
 *       AttemptAccounting.Escalate} {@code CannotExecute}</td></tr>
 * </table>
 *
 * <p>A {@code pending} reaches this table only from an executor whose describe declares no {@code
 * poll}, and is {@code infrastructure} there (wire-contract "Pending from a role whose caller cannot
 * poll"): a {@code transform} round of an executor declaring {@code poll} is handed to {@link
 * PendingPoll} by {@link TransformRound} and polled to its end, and a check's rounds are {@link
 * PendingPoll}'s from the start, so only the terminal result is classified (design D11 of
 * extract-agent-round-runner). A thrown executor failure reaches this class
 * as the {@code failed/infrastructure} result {@link RoundExecution} builds from it, so it takes
 * the same row. The engine issues no request again: {@code infrastructure} escalates. The one
 * repeat the factory makes happens above the binding, before a check's result reaches this table — a
 * {@code verdict} or {@code decision} request whose box the factory saw fail (the infrastructure
 * reason {@code environment}) is issued again, at most twice, by the one retry owner in
 * {@code :bootstrap} (design D13, D14 of add-decision-arbiter); retries an executor makes
 * inside its own run (an agent CLI's transport retries, an HTTP client's) are its own and are
 * already spent when its result arrives. No adapter decides a class: this is the only switch over
 * an {@link ExecutionResult}'s status, and the only constructor of {@link
 * EscalationReport.CannotExecute} outside the state mappers that rebuild one from the wire.
 *
 * <p>A reader that needs a fact of the status asks this class rather than reading the status itself
 * (design D21, D22 of migrate-verify-to-executor-contract, human decision 2026-11-12, keeping G4 of
 * define-executor-contract): {@link #verifiable} for the host snapshot, {@link #pending} for the
 * poll, {@link #failure} for a check round's answer, {@link #completed} for the provider-condition
 * closer's proof (design D18 of add-subscription-limit-gate). Each query is the table read once,
 * never a second table.
 *
 * <p>Pure and stateless (NFR-R1).
 *
 * <p>Implements FR7, FR2 of define-executor-contract; FR2, FR19 of migrate-verify-to-executor-contract;
 * FR10 of extract-agent-round-runner;
 * FR10 of add-subscription-limit-gate; FR5 of add-signal-transitions.
 */
public final class ExecutorOutcomeClassifier {

    /**
     * The reason a {@code pending} result escalates with: the executor's describe declares no {@code
     * poll}, so nothing can continue the round (wire-contract "Pending from a role whose caller cannot
     * poll"; the pending key is the executor's opaque text and is not quoted into the factory's own
     * prose).
     */
    static final UntrustedText UNPOLLABLE = UntrustedText.factory(
            "the executor returned pending, but its describe declares no poll (unsupported pending)");

    private ExecutorOutcomeClassifier() {}

    /**
     * Whether the engine goes on to verify the round: it completed, asked no question and gave no
     * signal the law refuses — the table's {@link AttemptAccounting.Proceed} rows, read from {@link
     * #classify} itself.
     *
     * @param result the round's result; never null
     * @param stage the stage the round ran; never null
     * @return true exactly when the result classifies as proceed
     */
    public static boolean verifiable(ExecutionResult result, StageDefinition stage) {
        return classify(result, stage) instanceof AttemptAccounting.Proceed;
    }

    /**
     * Whether the round completed — a decision request included, which {@link #verifiable} excludes:
     * the closer of provider conditions takes a completed round as proof the provider answers
     * (design D18 of add-subscription-limit-gate).
     *
     * @param result the round's result; never null
     * @return true exactly when the status is {@code completed}
     */
    public static boolean completed(ExecutionResult result) {
        return result.status() instanceof ExecutionResult.Completed;
    }

    /**
     * The facts of a round that has not finished: its key, wait hint, state and texts.
     *
     * @param result the round's result; never null
     * @return the pending status, or empty when the round ended
     */
    public static Optional<ExecutionResult.Pending> pending(ExecutionResult result) {
        return result.status() instanceof ExecutionResult.Pending pending ? Optional.of(pending) : Optional.empty();
    }

    /**
     * The failure a round reports: its class, reason, findings and details.
     *
     * @param result the round's result; never null
     * @return the failed status, or empty when the round completed or is pending
     */
    static Optional<ExecutionResult.Failed> failure(ExecutionResult result) {
        return result.status() instanceof ExecutionResult.Failed failed ? Optional.of(failed) : Optional.empty();
    }

    /**
     * Classifies one executor result. Exhaustive switches, no {@code default}, so a new status,
     * failure class or answer is a compile error here and nowhere else.
     *
     * @param result the round's result, reported or built from a thrown failure; never null
     * @param stage the stage the round ran, whose rules say which signals it may give; never null
     * @return the attempt accounting the result implies; never null
     */
    static AttemptAccounting classify(ExecutionResult result, StageDefinition stage) {
        return switch (result.status()) {
            case ExecutionResult.Completed ignored ->
                switch (result.answer()) {
                    case null -> new AttemptAccounting.Proceed(Optional.empty());
                    case ExecutionResult.VerdictReply reply -> new AttemptAccounting.Proceed(Optional.empty());
                    case ExecutionResult.DecisionRequest(var question, var options) ->
                        new AttemptAccounting.EndStage(
                                AttemptRecord.Result.DECISION_NEEDED,
                                new Stop.DecisionNeeded(question, ConsultOptions.ofGnome(options)));
                    case ExecutionResult.SignalReply reply -> SignalAdmission.of(reply, stage);
                };
            case ExecutionResult.Failed(var failureClass, var reason, var findings, var details) ->
                switch (failureClass) {
                    case QUALITY -> new AttemptAccounting.BurnAttempt(findings);
                    case INFRASTRUCTURE ->
                        new AttemptAccounting.Escalate(
                                new EscalationReport.CannotExecute(reason, result.denials()), true);
                    case LIMIT ->
                        new AttemptAccounting.EndStage(
                                AttemptRecord.Result.BUDGET_EXHAUSTED, new Stop.BudgetExhausted(reason));
                };
            case ExecutionResult.Pending ignored ->
                new AttemptAccounting.Escalate(new EscalationReport.CannotExecute(UNPOLLABLE, result.denials()), false);
        };
    }
}
