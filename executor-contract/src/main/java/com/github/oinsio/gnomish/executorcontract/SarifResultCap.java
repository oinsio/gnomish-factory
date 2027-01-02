package com.github.oinsio.gnomish.executorcontract;

import java.util.List;

/**
 * The cap on the results one answer's SARIF log carries, over all its runs: a {@link Answer.Verdict}'s
 * and an {@link Answer.Signal}'s findings alike. A log above the cap is refused whole rather than
 * cut: a cut could drop the one result that fails the threshold.
 *
 * <p>Implements FR3, NFR-S2 of define-executor-contract; FR5 of add-signal-transitions.
 */
final class SarifResultCap {

    private SarifResultCap() {}

    /** Refuses {@code runs} above the cap; {@code carrier} is the answer the refusal names. */
    static void check(List<SarifRun> runs, String carrier) {
        int count = 0;
        for (SarifRun run : runs) {
            count += run.results().size();
        }
        if (count > Answer.Verdict.MAX_RESULTS) {
            throw new IllegalArgumentException(carrier + " carries " + count + " SARIF results; at most "
                    + Answer.Verdict.MAX_RESULTS + " are read");
        }
    }
}
