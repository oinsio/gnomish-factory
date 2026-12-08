package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The executor-failure side of one round, for {@link RoundExecution}: the one operator line of
 * every executor failure (logging.md, "One failure, one log"), and the turn of a THROWN failure
 * into the {@code failed/infrastructure} {@link ExecutionResult} the {@link
 * ExecutorOutcomeClassifier} takes, so a throw and a reported infrastructure failure are classified
 * by one row (FR7 of define-executor-contract, design D10; FR10, NFR-O1 of add-stage-engine).
 *
 * <ul>
 *   <li>A throw — the port's own retries exhausted — is an ERROR under {@link
 *       OperatorEvent#EXECUTOR_THREW} with the cause as the throwable, since only here is the
 *       throwable in hand.
 *   <li>A reported {@code failed/infrastructure}, or a {@code pending} from an executor whose
 *       describe declares no {@code poll} ({@link AttemptAccounting.Escalate}; a declared {@code
 *       poll} hands it to {@link PendingPoll} instead, design D11 of extract-agent-round-runner), or
 *       a pending round's wait ended at the pending ceiling, is a WARN under {@link
 *       OperatorEvent#EXECUTOR_REPORTED_FAILURE} naming the round key and the reason.
 *   <li>A reported {@code failed/limit} ({@link Stop.BudgetExhausted}) is a WARN under {@link
 *       OperatorEvent#EXECUTOR_BUDGET_EXHAUSTED} naming the bound.
 *   <li>A failed round whose free-space probe could not be read ({@link FailedRoundGate}) is a WARN
 *       under {@link OperatorEvent#FAILED_ROUND_DISK_PROBE_UNREAD} naming the round, the probe's
 *       failure as the throwable (FR15 of harden-verification-integrity).
 *   <li>An arbiter's decision that could not be recorded ({@link DecisionTransition}) is an ERROR
 *       under {@link OperatorEvent#DECISION_RECORD_FAILED} naming the asking round, the record's
 *       failure as the throwable (FR5, NFR-R1 of add-decision-arbiter).
 * </ul>
 *
 * <p>Every other accounting — a completed round, a decision request, a quality failure the next
 * attempt answers — writes nothing here. Stateless (NFR-R1).
 *
 * <p>Implements FR10, NFR-O1 of add-stage-engine; FR7, NFR-O2 of define-executor-contract; FR15 of
 * harden-verification-integrity; FR5, NFR-R1 of add-decision-arbiter.
 */
final class RoundFailures {

    private static final Logger log = LoggerFactory.getLogger(RoundFailures.class);

    private RoundFailures() {}

    /**
     * Logs a thrown executor failure at ERROR — its one operator line — and turns it into the
     * {@code failed/infrastructure} result the classifier takes (design D10): the rendered stack
     * trace as its reason, no usage, an empty trace, no denials. An adapter that ran a round of
     * its own reports its failure as a result, with the round's denials, instead of throwing
     * (FR7 of define-executor-contract); a throw is what fails before any round exists.
     */
    static ExecutionResult thrown(AttemptKey key, RuntimeException ex) {
        log.error(OperatorEvent.EXECUTOR_THREW.head() + "executor threw for {}", key, ex);
        var status = new ExecutionResult.Failed(
                ExecutionResult.FailureClass.INFRASTRUCTURE, StackTraces.render(ex), List.of(), null);
        return new ExecutionResult(status, null, ExecutorUsage.none(), new ToolTrace(key, List.of()), List.of());
    }

    /**
     * Writes the round's operator line when its accounting is a reported failure.
     *
     * @param key the round's correlation key; never null
     * @param accounting the classifier's accounting of the reported result; never null
     */
    static void reported(AttemptKey key, AttemptAccounting accounting) {
        if (accounting instanceof AttemptAccounting.Escalate escalate) {
            var report = escalate.report();
            log.warn(
                    OperatorEvent.EXECUTOR_REPORTED_FAILURE.head()
                            + "executor reported a failure the stage cannot run past for {}: {}",
                    key,
                    report.cause().forLog());
        } else if (accounting instanceof AttemptAccounting.EndStage end
                && end.stop() instanceof Stop.BudgetExhausted(var bound)) {
            log.warn(
                    OperatorEvent.EXECUTOR_BUDGET_EXHAUSTED.head() + "executor reached a bound for {}: {}",
                    key,
                    bound.forLog());
        }
    }

    /**
     * Writes the one operator line of a failed round whose free-space probe could not be read: the
     * failure keeps its class (FR15 of harden-verification-integrity, design D17 as amended 2026-12-04).
     *
     * @param key the failed round's correlation key; never null
     * @param unread what the probe threw; never null
     */
    static void diskProbeUnread(AttemptKey key, RuntimeException unread) {
        log.warn(
                OperatorEvent.FAILED_ROUND_DISK_PROBE_UNREAD.head()
                        + "the runtime's free space could not be read after the failed round {}; the failure keeps"
                        + " its class",
                key,
                unread);
    }

    /**
     * Writes the one operator line of an arbiter's decision the branch could not record: the run
     * ends aborted at the asking round (FR5, NFR-R1 of add-decision-arbiter, design D12).
     *
     * @param key the asking round's correlation key; never null
     * @param failure what the decision append threw; never null
     */
    static void decisionRecordFailed(AttemptKey key, RuntimeException failure) {
        log.error(
                OperatorEvent.DECISION_RECORD_FAILED.head() + "recording the arbiter's decision failed for {}",
                key,
                failure);
    }
}
