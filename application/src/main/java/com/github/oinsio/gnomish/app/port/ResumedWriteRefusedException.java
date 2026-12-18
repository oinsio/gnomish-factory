package com.github.oinsio.gnomish.app.port;

import com.github.oinsio.gnomish.domain.engine.RecordedOutcome;
import java.io.Serial;

/**
 * Thrown by {@link TaskRepository#resumeFrom} when the branch tip's {@code task.json} records no
 * outcome — there is nothing for the resumed write to consume. Nothing was written: the refusal is
 * decided on what the tip alone shows, before any commit step (design D4, NFR-R2 of
 * make-checkpoint-gate-durable), so a resumed write repeated on a tip it already moved refuses and
 * changes nothing, and the attempt reset it carries is granted once.
 *
 * <p>{@link TaskRepository#apply} throws it too, for every return or arbiter's decision the task
 * run refuses (design D17 of model-task-run-aggregate): with the first form when the tip records
 * no outcome, and with {@link #ResumedWriteRefusedException(String, RecordedOutcome)} when the
 * outcome it records is one the event does not consume, the refusal naming it.
 *
 * <p>Implements FR7, NFR-R2 of make-checkpoint-gate-durable; FR14 of model-task-run-aggregate.
 */
public final class ResumedWriteRefusedException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /** @param taskId the task whose resumed write was refused; never blank */
    public ResumedWriteRefusedException(String taskId) {
        super("resumed write refused for task \"" + taskId
                + "\": the branch tip records no outcome to consume (outcome is already null)");
    }

    /**
     * A refusal of an event the recorded outcome does not admit: a reply on an outcome that is no
     * escalation, a bare return of a pause at its gate or of a completion, an arbiter's decision
     * while an outcome is recorded.
     *
     * @param taskId the task whose write was refused; never blank
     * @param recorded the outcome the branch tip records; never null
     */
    public ResumedWriteRefusedException(String taskId, RecordedOutcome recorded) {
        super("resumed write refused for task \"" + taskId + "\": the branch tip records the outcome "
                + recorded.getClass().getSimpleName() + ", which this event does not consume");
    }
}
