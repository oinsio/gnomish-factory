package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.domain.engine.RecordedOutcome;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The resumed write's log line, owned once for both media (NFR-O1 of make-checkpoint-gate-durable,
 * design D4): {@link LifecycleWrite} writes it after either repository landed a return with no
 * reply.
 *
 * <p>The refusal of a return over a tip that records no outcome is no longer decided here: the
 * task run refuses it ({@code RunRefusal.NO_OUTCOME}), and {@code LifecycleRefusal.of} throws it as
 * the same {@code ResumedWriteRefusedException} (design D17 of model-task-run-aggregate).
 *
 * <p>Implements NFR-O1 of make-checkpoint-gate-durable; FR14 of model-task-run-aggregate.
 */
final class ResumedWriteCheck {

    private static final Logger log = LoggerFactory.getLogger(ResumedWriteCheck.class);

    private ResumedWriteCheck() {}

    /**
     * The resumed write's INFO line, after its commit landed (NFR-O1): the task, the outcome it
     * consumed and the position the task resumes at.
     *
     * @param taskId the resumed task
     * @param consumed the outcome the commit cleared
     * @param reset the state the commit wrote
     */
    static void resumed(String taskId, RecordedOutcome consumed, TaskState reset) {
        log.info(
                "resumed write for task {}: the recorded {} outcome is consumed, position now {}",
                taskId,
                consumed.getClass().getSimpleName(),
                reset.position());
    }
}
