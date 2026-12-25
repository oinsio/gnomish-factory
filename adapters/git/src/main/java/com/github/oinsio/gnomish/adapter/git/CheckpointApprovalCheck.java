package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.domain.engine.Position;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The approval write's two log lines, owned once for both media (FR3, NFR-O1 of
 * make-checkpoint-gate-durable, design D2): {@link LifecycleWrite} writes them for either
 * repository, so the refusal is one catalogued WARN however many media emit it.
 *
 * <p>The rule of the refusal is no longer decided here: the task run refuses an approval away from
 * its gate ({@code RunRefusal.NOT_AT_GATE}), and {@code LifecycleRefusal.of} throws it as the same
 * {@link com.github.oinsio.gnomish.app.port.CheckpointApprovalRefusedException} (design D17 of
 * model-task-run-aggregate). A position read from an earlier tip therefore still never opens a gate
 * the task has since reached, and an approval repeated over a tip it already moved still refuses
 * (NFR-R2).
 *
 * <p>Implements FR3, NFR-O1, NFR-R2 of make-checkpoint-gate-durable; FR14 of model-task-run-aggregate.
 */
final class CheckpointApprovalCheck {

    private static final Logger log = LoggerFactory.getLogger(CheckpointApprovalCheck.class);

    private CheckpointApprovalCheck() {}

    /**
     * The catalogued WARN of a refused approval: of an approval the task run decided is away from
     * its gate ({@code RunRefusal.NOT_AT_GATE}, design D17 of model-task-run-aggregate), which
     * {@link LifecycleWrite} writes before it throws the exception {@code LifecycleRefusal.of}
     * names (D23). The one call site of the line (one code, one call site), written when nothing is
     * written. The line names only the gate and the tip.
     *
     * @param taskId the task being approved
     * @param gate the gate the caller asked to open
     * @param tipPosition the position the registered commit records
     */
    static void refusedLine(String taskId, Position.AwaitingApproval gate, Position tipPosition) {
        log.warn(
                OperatorEvent.CHECKPOINT_APPROVAL_REFUSED.head()
                        + "checkpoint approval refused for task {}: asked to open the gate after stage '{}', but the"
                        + " branch tip is at {}; nothing was written",
                taskId,
                gate.stage(),
                tipPosition);
    }

    /**
     * The approval's INFO line, after its commit landed (NFR-O1): the task, the stage whose gate
     * opened and where the task now stands.
     *
     * @param taskId the approved task
     * @param gate the gate that opened
     * @param approved the state the approval committed
     */
    static void approved(String taskId, Position.AwaitingApproval gate, TaskState approved) {
        log.info(
                "checkpoint approved for task {}: the gate after stage '{}' is open, position now {}",
                taskId,
                gate.stage(),
                approved.position());
    }
}
