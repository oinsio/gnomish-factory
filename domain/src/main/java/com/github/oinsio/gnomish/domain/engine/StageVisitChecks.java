package com.github.oinsio.gnomish.domain.engine;

import java.util.List;
import java.util.OptionalInt;
import org.jspecify.annotations.Nullable;

/**
 * What a recorded {@link StageVisit} may carry, checked by its canonical constructor, so no writer and
 * no reader builds a visit that no transition of {@link TaskState} leaves. Kept outside the record
 * because PIT exempts a guard in a record's constructor and cannot redefine a record's own methods
 * (hcoles/pitest#1285), so these stay in the mutation scope.
 *
 * <p>Implements FR1 of model-task-run-aggregate; FR6, FR12 of add-signal-transitions.
 */
final class StageVisitChecks {

    private StageVisitChecks() {}

    /** Refuses a visit number that is not positive. */
    static void requirePositive(int number) {
        if (number < 1) {
            throw new IllegalArgumentException("StageVisit.number must be positive, got " + number);
        }
    }

    /**
     * Refuses a signalled visit with no reason, and a reason on a visit that reached its stage without
     * a signal. A returned or decided visit may carry a reason or none: the visit before it had none,
     * or its state file was written before the reason was kept.
     */
    static void requireReasonOfOpening(VisitOpening opening, @Nullable EntryReason reason) {
        if (opening == VisitOpening.SIGNALLED) {
            if (reason == null) {
                throw new IllegalArgumentException(
                        "StageVisit.reason must be present on a signalled visit, opening " + opening);
            }
        } else if (reason != null && !opening.keepsEntryReason()) {
            throw new IllegalArgumentException(
                    "StageVisit.reason must be absent on a visit that changed the stage without a signal, opening "
                            + opening);
        }
    }

    /**
     * Refuses a visit whose signal a decision gave with no number of that decision, a number on any
     * other visit, and a number that does not count from one (design D13 as amended). The one place the
     * reason and the number are joined.
     */
    static void requireDecisionOfReason(@Nullable EntryReason reason, OptionalInt decision) {
        boolean owed = reason != null && reason.source().givenByDecision();
        if (owed && decision.isEmpty()) {
            throw new IllegalArgumentException(
                    "StageVisit.decision must be present on a visit an arbiter's or a human's signal explains");
        }
        if (!owed && decision.isPresent()) {
            throw new IllegalArgumentException(
                    "StageVisit.decision must be absent on a visit no decision's signal explains");
        }
        if (decision.isPresent() && decision.getAsInt() < 1) {
            throw new IllegalArgumentException("StageVisit.decision must be positive, got " + decision.getAsInt());
        }
    }

    /**
     * Refuses findings on a visit no round's signal explains: one with no reason, and one whose signal an
     * arbiter or a human gave, who gives a text and no findings (FR12, FR13).
     */
    static List<VerdictAnswer.Result> requireFindingsOfRound(
            @Nullable EntryReason reason, List<VerdictAnswer.Result> findings) {
        boolean givenByRound = reason != null && !reason.source().givenByDecision();
        if (!givenByRound && !findings.isEmpty()) {
            throw new IllegalArgumentException(
                    "StageVisit.findings must be empty on a visit no round's signal explains");
        }
        return findings;
    }
}
