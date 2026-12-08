package com.github.oinsio.gnomish.app.port.git;

import com.github.oinsio.gnomish.domain.engine.Decision;
import java.util.Objects;

/**
 * The last decision a task's registered commit records, as the branch keeps it (design D9, D12 step 5
 * of add-decision-arbiter): the decision itself, its number — its position in the task's decision
 * list, counted from one, the number a {@code Supersedes: #<n>} reply names — and the decision commit,
 * the commit of the task branch's first-parent history that appended it. One read produces all three
 * ({@link TaskStoreGit#lastDecision}), so the advisory note the live consult posts and the note a
 * pickup re-posts name the same commit through the same parse ({@code crash-consistency.md} item 14).
 *
 * <p>Implements FR8, NFR-R1 of add-decision-arbiter.
 *
 * @param decision the decision as the branch records it; never null
 * @param number its position in the task's decision list, counted from one
 * @param decisionCommit the full object id of the commit that appended it; never blank
 */
public record RecordedDecision(Decision decision, int number, String decisionCommit) {

    public RecordedDecision {
        Objects.requireNonNull(decision, "decision");
        if (number < 1) {
            throw new IllegalArgumentException("a decision's number counts from one, was " + number);
        }
        if (decisionCommit.isBlank()) {
            throw new IllegalArgumentException("a recorded decision names the commit that appended it");
        }
    }
}
