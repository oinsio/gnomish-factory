package com.github.oinsio.gnomish.domain.engine;

import java.util.List;
import java.util.Optional;

/**
 * What one executor result means for the stage's attempt accounting — the one answer {@link
 * ExecutorOutcomeClassifier} gives (FR7 of define-executor-contract, design D4, D10). The round
 * mechanics shape a round from it and the attempt loop routes on it; neither reads the result's
 * status again.
 *
 * <ul>
 *   <li>{@link Proceed} — {@code completed} with no answer, or with a signal the law lets the stage
 *       give: the verify chain judges the round, and its verdict decides whether an attempt is burned
 *       and whether the signal counts.
 *   <li>{@link BurnAttempt} — {@code failed/quality}, or a signal the law does not let the stage give
 *       (design D5 of add-signal-transitions): the round is recorded with the findings and burns one
 *       attempt; no check runs.
 *   <li>{@link EndStage} — the round is recorded WITHOUT burning an attempt and its {@link Stop}
 *       ends the stage: a {@code decision-request} answer ({@link Stop.DecisionNeeded}) or {@code
 *       failed/limit} ({@link Stop.BudgetExhausted}).
 *   <li>{@link Escalate} — {@code failed/infrastructure}, a thrown executor failure, or {@code
 *       pending} from an executor whose describe declares no {@code poll} (one that declares it is
 *       polled to its end by {@link PendingPoll} first, design D11 of extract-agent-round-runner,
 *       and only the terminal result is classified): nothing is recorded, no attempt is burned, and the stage
 *       escalates {@link EscalationReport.CannotExecute} from the state the round started from.
 * </ul>
 *
 * <p>Implements FR7 of define-executor-contract; FR10 of extract-agent-round-runner; FR5 of
 * add-signal-transitions.
 */
sealed interface AttemptAccounting
        permits AttemptAccounting.Proceed,
                AttemptAccounting.BurnAttempt,
                AttemptAccounting.EndStage,
                AttemptAccounting.Escalate {

    /**
     * A {@code completed} round the verify chain's verdict decides on.
     *
     * @param signal the signal the round gave, empty when it gave none
     */
    record Proceed(Optional<RoundSignal> signal) implements AttemptAccounting {}

    /**
     * A {@code failed/quality} round, or one whose signal the law refused: recorded with its findings,
     * one attempt burned.
     *
     * @param findings what the round found wrong, fed to the next attempt; defensively copied
     */
    record BurnAttempt(List<Finding> findings) implements AttemptAccounting {

        public BurnAttempt {
            findings = List.copyOf(findings);
        }
    }

    /**
     * A round recorded unburned whose stop ends the stage; {@code result} is the record's
     * classification and {@code stop} the escalation content it carries, so the escalation and a
     * later pickup's re-escalation both read it from the record (FR5 of
     * make-checkpoint-gate-durable).
     *
     * @param result the recorded round's classification, of the kind {@code stop} names; never null
     * @param stop the stop the record carries; never null and never {@link Stop.None}
     */
    record EndStage(AttemptRecord.Result result, Stop stop) implements AttemptAccounting {}

    /**
     * A round that records nothing and escalates its report from the state it started from.
     *
     * @param report the escalation the stage ends with; never null
     * @param failed whether the result was a failure — {@code failed/infrastructure}, reported or
     *     thrown — rather than a {@code pending} no one can poll: the fact the attempt loop's
     *     failed-round gate asks the free-space probe on (FR15 of harden-verification-integrity)
     */
    record Escalate(EscalationReport.CannotExecute report, boolean failed) implements AttemptAccounting {}
}
