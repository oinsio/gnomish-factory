package com.github.oinsio.gnomish.app.port;

import com.github.oinsio.gnomish.domain.engine.Position;
import com.github.oinsio.gnomish.domain.engine.RunCommand;
import com.github.oinsio.gnomish.domain.engine.RunRefusal;
import com.github.oinsio.gnomish.domain.engine.TaskRun;
import java.util.Objects;

/**
 * The one owner of which exception a refused lifecycle event is thrown as (FR14, design D12 and D23
 * of model-task-run-aggregate): every implementation of {@link LifecycleEvents} throws a {@link
 * com.github.oinsio.gnomish.domain.engine.RunChange.Refused} answer through {@link #of}, so a refusal
 * reads the same on a task branch and in memory. A return and an arbiter's decision become a {@link
 * ResumedWriteRefusedException} (a reply at a gate as well, naming the outcome when one is
 * recorded), an approval away from its gate a {@link
 * CheckpointApprovalRefusedException}.
 *
 * <p>This class writes no line. The catalogued WARN of a refused approval is the branch writer's,
 * written before it throws; a run in memory meets no approval.
 *
 * <p>Implements FR14 of model-task-run-aggregate.
 */
public final class LifecycleRefusal {

    private LifecycleRefusal() {}

    /**
     * The exception a refused event is thrown as.
     *
     * @param taskId the task whose event was refused; never blank
     * @param run the run that refused it, as the medium recorded it; never null
     * @param refusal why the run refused; never null
     * @param command the refused event; never null, and an approval for {@link RunRefusal#NOT_AT_GATE}
     * @return the refusal to throw; never null
     */
    public static RuntimeException of(String taskId, TaskRun run, RunRefusal refusal, RunCommand command) {
        return switch (refusal) {
            case NO_OUTCOME -> new ResumedWriteRefusedException(taskId);
            case NOT_AN_ESCALATION, OUTCOME_RECORDED ->
                new ResumedWriteRefusedException(taskId, Objects.requireNonNull(run.outcome()));
            case REPLY_AT_GATE -> refusedAtGate(taskId, run);
            case NOT_AT_GATE ->
                new CheckpointApprovalRefusedException(
                        taskId, gateOf(command), run.state().position());
        };
    }

    // A reply at a gate is refused before the run reads its outcome, so the gate may record none.
    private static ResumedWriteRefusedException refusedAtGate(String taskId, TaskRun run) {
        var recorded = run.outcome();
        return recorded == null
                ? new ResumedWriteRefusedException(taskId)
                : new ResumedWriteRefusedException(taskId, recorded);
    }

    // The gate an approval names: the one command the run refuses as away from its gate.
    private static Position.AwaitingApproval gateOf(RunCommand command) {
        if (command instanceof RunCommand.Approve approve) {
            return approve.gate();
        }
        throw new IllegalStateException("only an approval is refused as away from its gate, not " + command);
    }
}
