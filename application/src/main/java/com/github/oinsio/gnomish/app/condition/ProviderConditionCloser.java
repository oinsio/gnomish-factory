package com.github.oinsio.gnomish.app.condition;

import com.github.oinsio.gnomish.app.port.tracker.ConditionKey;
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef;
import com.github.oinsio.gnomish.app.port.tracker.ConditionTracker;
import com.github.oinsio.gnomish.domain.engine.ConsultOutcome;
import com.github.oinsio.gnomish.domain.engine.ExecutionResult;
import com.github.oinsio.gnomish.domain.engine.ExecutorOutcomeClassifier;
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage;
import com.github.oinsio.gnomish.domain.engine.UsageProvenance;
import com.github.oinsio.gnomish.domain.engine.port.RoundEnd;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The closer of provider conditions (design D6, D10, D18 of add-subscription-limit-gate; the
 * single-owner row "The round port: gate and closer"): the one production caller of the tracker
 * port's {@code closeCondition} ({@code ProviderConditionOwnerSpec}). Told the end of a round {@link
 * ProviderRoundGate} admitted, it closes the conditions of that admission that cover the round's
 * configured model, when the round proved the provider answers.
 *
 * <p><b>The proof</b> ({@link #provesAnswer}): a stage round or an executor check whose result is
 * {@code Completed} — a decision request included, asked of the status's one owner {@link
 * ExecutorOutcomeClassifier#completed} — or a consult that answered, {@code Decided} or
 * {@code CannotDecide}; in both cases with usage its executor reported ({@link
 * UsageProvenance#REPORTED}). A round with no reported usage — an executor that reports none, a
 * Claude round whose usage could not be read — closes nothing by success; a human closes that
 * condition.
 *
 * <p><b>What is closed.</b> Only the conditions the admission holds, read before the round: one
 * recorded while the round ran is not among them and stays open. Of those, only a condition whose
 * scope covers the round's model ({@link com.github.oinsio.gnomish.domain.engine.ModelScope#covers},
 * so a round with no configured model closes an all-model condition only). Each condition is judged by its own scope
 * (design D20): of an all-model condition and a family's of one key, a round on another model closes
 * the first alone. A folded condition is
 * closed task by task, every one of its {@link ProviderCondition#refs} (D10, "One close ends every
 * duplicate"). Time plays no part: the gate that refuses admits no round a condition in force covers,
 * so under it only a due condition can be closed; the gate of an explicit {@code take <ref>} admits
 * every round, and its proof closes a condition in force (D8).
 *
 * <p><b>A failed close</b> is logged and left: one WARN per condition task the tracker did not
 * close, and the closer goes on with the rest. The task stays open, holds nothing once its time has
 * come, and the next proving round it covers closes it — the frozen state of the kill-window row "a
 * close of several folded conditions, part-way".
 *
 * <p>Holds no lock and no state; immutable after construction.
 *
 * <p>Implements FR10, FR13, NFR-R2 of add-subscription-limit-gate.
 */
final class ProviderConditionCloser {

    private static final Logger log = LoggerFactory.getLogger(ProviderConditionCloser.class);

    private final ConditionTracker tracker;

    /** @param tracker the tracker the round's conditions were read from; never null */
    ProviderConditionCloser(ConditionTracker tracker) {
        this.tracker = tracker;
    }

    /**
     * Closes the conditions of {@code admission} the round proved ended.
     *
     * @param admission what the gate read before the round; never null
     * @param end the round's final result; never null
     */
    void told(ProviderAdmission admission, RoundEnd end) {
        if (!provesAnswer(end)) {
            return;
        }
        for (ProviderCondition condition : admission.open()) {
            if (condition.identity().scope().covers(admission.model())) {
                condition.refs().forEach(ref -> close(condition.identity().key(), ref));
            }
        }
    }

    /**
     * Whether {@code end} proves the provider answers (D18): a completed result or an answered
     * consult, with reported usage.
     */
    static boolean provesAnswer(RoundEnd end) {
        return switch (end) {
            case RoundEnd.Executed(ExecutionResult result) ->
                ExecutorOutcomeClassifier.completed(result) && reported(result.usage());
            case RoundEnd.Consulted(ConsultOutcome outcome) ->
                !(outcome instanceof ConsultOutcome.CannotConsult) && reported(outcome.usage());
        };
    }

    private static boolean reported(ExecutorUsage usage) {
        return usage.provenance() == UsageProvenance.REPORTED;
    }

    private void close(ConditionKey key, ConditionRef ref) {
        try {
            tracker.closeCondition(ref);
        } catch (RuntimeException unclosed) {
            log.warn(
                    OperatorEvent.PROVIDER_CONDITION_NOT_CLOSED.head()
                            + "condition task {} of executor '{}', account '{}' could not be closed after a round"
                            + " proved the provider answers; it stays open, and the next such round closes it",
                    ref.id(),
                    key.executor(),
                    key.account(),
                    unclosed);
        }
    }
}
