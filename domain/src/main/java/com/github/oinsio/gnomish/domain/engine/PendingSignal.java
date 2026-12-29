package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.pipeline.Signal;
import com.github.oinsio.gnomish.domain.pipeline.SignalSource;
import java.util.List;

/**
 * The signal a passing round of a {@code manual} stage gave, recorded at the stage's gate until the
 * gate is approved (glossary "Pending signal"; design D12 of add-signal-transitions): the approval
 * write follows it, and the approval commit and the decision commit of a reply at the gate remove
 * it. A {@link TaskState} at a gate carries at most one; every other state carries none.
 *
 * <p>Only a round's own signal waits at a gate. A decision's signal is followed in the commit that
 * records the decision, at a gate as at a stage (rows 17, 19 and 22 of the state table), so the source
 * is always {@link SignalSource#STAGE}. Another source is refused here: the approval would open a visit
 * that owes the number of a decision nobody recorded ({@link StageVisit}).
 *
 * <p>The findings the round gave with the signal wait here with it, and the visit the approval opens
 * takes them over (FR12): the round that wrote them is over, so nothing else could hand them on.
 *
 * <p>Implements FR11, FR12 of add-signal-transitions.
 *
 * @param signal the signal the gate's passing round gave
 * @param source who gave the signal; never a source a decision speaks through
 * @param findings the findings the round gave with the signal, in the order written; copied,
 *     unmodifiable, empty when it gave none
 */
public record PendingSignal(Signal signal, SignalSource source, List<VerdictAnswer.Result> findings) {

    public PendingSignal {
        requireNoDecision(source);
        findings = List.copyOf(findings);
    }

    /**
     * Refuses a source a decision speaks through; a static method, not inline, because PIT's record
     * filter would exempt a guard in the canonical constructor from the mutation gate.
     */
    private static void requireNoDecision(SignalSource source) {
        if (source.givenByDecision()) {
            throw new IllegalArgumentException(
                    "PendingSignal.source must be stage, a decision's signal is followed when it is recorded, got "
                            + source.wire());
        }
    }
}
