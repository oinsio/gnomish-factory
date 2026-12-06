package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.pipeline.Severity;
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import org.slf4j.Logger;

/**
 * The operator's line for a verify check that cannot verify, written by {@link VerifyOrchestrator}
 * at the decision — one line for one fault (factory-logging, "No silent degradation"). An advisory
 * check of any kind is named unavailable and the chain goes on without it (FR6, design D5 of
 * harden-verification-integrity); a blocking judge check names the reason and details its round's
 * answer was derived to. A blocking non-judge check's cannot-verify is the escalation's to report,
 * and a thrown adapter has the orchestrator's ERROR instead, so neither gets a line here. Pure
 * function over values: no state.
 *
 * <p>It decides and words the line; it holds no logger. The line is written on the orchestrator's
 * own, which the orchestrator hands in: ADR 0004 (accepted deviation 1, pinned by {@code
 * DomainLoggerAllowlistSpec}) lets exactly four domain classes hold a logger, and this line is the
 * orchestrator's, which is one of them.
 *
 * <p>Implements FR6 of harden-verification-integrity; FR4 of extract-agent-round-runner.
 */
final class UnverifiedCheckLines {

    private UnverifiedCheckLines() {}

    /**
     * Writes the line {@code check}'s {@code verdict} owes the operator, if any.
     *
     * @param log the orchestrator's logger the line is written on; never null
     * @param check the check as the stage declared it; never null
     * @param ref the check's identity, named in the line; never null
     * @param verdict the verdict its round's answer was derived to; never null
     */
    static void warnIfCannotVerify(Logger log, VerifyCheck check, CheckRef ref, Verdict verdict) {
        if (!(verdict instanceof Verdict.CannotVerify cannotVerify)) {
            return;
        }
        if (check.severity() == Severity.ADVISORY) {
            log.warn(
                    OperatorEvent.ADVISORY_CHECK_UNAVAILABLE.head()
                            + "advisory check {} unavailable, the chain goes on without it: {} ({})",
                    ref.label().forLog(),
                    cannotVerify.reason().forLog(),
                    cannotVerify.details().forLog());
        } else if (check instanceof VerifyCheck.Judge) {
            log.warn(
                    OperatorEvent.JUDGE_CANNOT_VERIFY_BY_DECISION.head() + "judge check {} cannot verify: {} ({})",
                    ref.label().forLog(),
                    cannotVerify.reason().forLog(),
                    cannotVerify.details().forLog());
        }
    }
}
