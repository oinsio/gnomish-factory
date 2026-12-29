package com.github.oinsio.gnomish.domain.engine;

import java.util.List;

/**
 * What a stage is told about why the task stands at it (FR12, design D13 as amended, D16 of
 * add-signal-transitions). The engine hands it to the executor in the round's request, and the
 * briefing prints it without looking anything up. {@link EntryReading#of} is the one place that builds
 * it for a round.
 *
 * <p>Implements FR12 of add-signal-transitions.
 */
public sealed interface EntryExplanation {

    /** No signal sent the task to the stage, or the request is no stage round's; there is nothing to tell. */
    record NoReason() implements EntryExplanation {}

    /**
     * A signal sent the task to the stage.
     *
     * @param reason the rule the transition followed and the source of its signal
     * @param decision the decision that gave the signal; {@link EntryDecision.NotGiven} exactly when the
     *     source is one no decision speaks through
     * @param findings the findings the round gave with the signal, in the order written; copied,
     *     unmodifiable, empty when it gave none or a decision gave the signal ({@link StageVisit#findings})
     */
    record BySignal(EntryReason reason, EntryDecision decision, List<VerdictAnswer.Result> findings)
            implements EntryExplanation {

        public BySignal {
            if (reason.source().givenByDecision() == (decision instanceof EntryDecision.NotGiven)) {
                throw new IllegalArgumentException(
                        "EntryExplanation.BySignal.decision must be given exactly when the source is an arbiter or a human, source "
                                + reason.source().wire());
            }
            findings = List.copyOf(findings);
        }
    }
}
