package com.github.oinsio.gnomish.domain.engine;

import java.util.List;

/**
 * A signal whose transition was refused, recorded in the commit that records the signal (glossary
 * "Refused transition"; design D11 of add-signal-transitions): the round's commit for a signal of the
 * stage (row 14 of its state table), the decision's for a signal of a decision (row 18). A {@link
 * TaskState} carries at most one, in {@link TaskState#refusedTransition}.
 *
 * <p>The findings the round gave with the signal are kept here, because a refused signal opens no
 * visit that could hold them and the round's own record keeps the signal's name only. A decision gives
 * a text and no findings, so findings beside a decision's signal are refused.
 *
 * <p>Implements FR7, FR9, NFR-R2 of add-signal-transitions.
 *
 * @param reason the rule the transition would have followed and who gave the signal
 * @param findings the findings the round gave with the signal, in the order written; copied,
 *     unmodifiable, empty when it gave none and always empty for a decision's signal
 */
public record RefusedSignal(EntryReason reason, List<VerdictAnswer.Result> findings) {

    public RefusedSignal {
        requireFindingsOfRound(reason, findings);
        findings = List.copyOf(findings);
    }

    /**
     * Refuses findings beside a decision's signal; a static method, not inline, because PIT's record
     * filter would exempt a guard in the canonical constructor from the mutation gate.
     */
    private static void requireFindingsOfRound(EntryReason reason, List<VerdictAnswer.Result> findings) {
        if (reason.source().givenByDecision() && !findings.isEmpty()) {
            throw new IllegalArgumentException(
                    "RefusedSignal.findings must be empty for a decision's signal, got the source "
                            + reason.source().wire());
        }
    }
}
