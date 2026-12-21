package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.TaskRepository;
import com.github.oinsio.gnomish.domain.engine.Position;
import com.github.oinsio.gnomish.domain.engine.RunChange;
import com.github.oinsio.gnomish.domain.engine.RunCommand;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;

/**
 * The one way a resume opens a gate (design D2, D7 of make-checkpoint-gate-durable; design D17 of
 * model-task-run-aggregate): the approval is the {@link RunCommand.Approve} command applied through
 * {@link TaskRepository#apply}, naming the gate read off the tip (pattern matched from the gated
 * state, never constructed) and the pinned definition. The task run decides the state past the
 * gate inside the write, and the continuation runs from the state of the run the write applied.
 * Shared by the four callers that hold a pinned definition: the two {@code run} continuations
 * ({@link GitResumeContinuation#resumePaused}, {@link ContainerResumeOutcomes#resumePaused}) and the
 * two {@code take} mechanics ({@link HostResumeMechanics#approveCheckpoint}, {@link
 * ContainerResumeMechanics#approveCheckpoint}).
 *
 * <p>Implements FR3, FR4, FR7 of make-checkpoint-gate-durable; FR9, FR14 of
 * model-task-run-aggregate.
 */
final class CheckpointApproval {

    private CheckpointApproval() {}

    /**
     * Applies the approval and returns the state of the run the write applied, the state the engine
     * continues from. A refusal arrives as the exception the write throws; an answer an approval
     * cannot have is an internal fault.
     *
     * @param repository the medium's lifecycle writer; never null
     * @param taskId the task whose branch is at the gate
     * @param gated the state read off the tip; its position is a gate
     * @param definition the task's pinned pipeline; the gate's stage is resolved against it
     * @return the state of the applied run, past the gate; never itself a gate
     * @throws IllegalStateException when {@code gated} is not at a gate, when the gate's stage is not
     *     declared in {@code definition}, or when the write answers anything but an applied run;
     *     nothing was written
     * @throws com.github.oinsio.gnomish.app.port.CheckpointApprovalRefusedException when the tip no
     *     longer sits at this gate; nothing was written, and a kept box is left as it was, since no
     *     step removes one before a lifecycle write (design D20 of model-task-run-aggregate)
     */
    static TaskState approve(TaskRepository repository, String taskId, TaskState gated, PipelineDefinition definition) {
        if (!(gated.position() instanceof Position.AwaitingApproval gate)) {
            throw new IllegalStateException(
                    "the tip of " + taskId + " is at " + gated.position() + ", not at a gate; nothing to approve");
        }
        return switch (repository.apply(taskId, new RunCommand.Approve(gate, definition))) {
            case RunChange.Applied(var run) -> run.state();
            case RunChange.Unchanged ignored -> throw notApproved(taskId, "changed nothing");
            case RunChange.StillAsked ignored -> throw notApproved(taskId, "is still asked");
            case RunChange.Refused(var refusal) -> throw notApproved(taskId, "was refused " + refusal);
        };
    }

    /**
     * The {@code run --resume} checkpoint continuation, shared by {@link
     * GitResumeContinuation#resumePaused} and {@link ContainerResumeOutcomes#resumePaused}: at a
     * gate — whether or not its park was recorded — the approval commit opens it (FR4); a legacy
     * {@code paused} outcome recorded past its stage, which no gate holds, is returned with no reply,
     * and the task run consumes it with the state kept as recorded (FR7, design D4; row 14 of
     * model-task-run-aggregate's state table), as {@code take}'s return of the same tip is. Either
     * way one commit lands before the engine runs, and the container continuation settles its kept
     * box only after it (design D20 of model-task-run-aggregate).
     *
     * @return the state the engine continues from
     * @throws com.github.oinsio.gnomish.app.port.ResumedWriteRefusedException when the tip no
     *     longer records the outcome; nothing was written
     */
    static TaskState continuePause(
            TaskRepository repository, String taskId, TaskState recorded, PipelineDefinition definition) {
        if (recorded.position() instanceof Position.AwaitingApproval) {
            return approve(repository, taskId, recorded, definition);
        }
        return switch (repository.apply(taskId, new RunCommand.ReturnWithoutReply())) {
            case RunChange.Applied(var run) -> run.state();
            case RunChange.Unchanged ignored -> throw notApplied(taskId, "changed nothing");
            case RunChange.StillAsked ignored -> throw notApplied(taskId, "is still asked");
            case RunChange.Refused(var refusal) -> throw notApplied(taskId, "was refused " + refusal);
        };
    }

    private static IllegalStateException notApproved(String taskId, String answer) {
        return new IllegalStateException("the approval of the gate of " + taskId + " " + answer);
    }

    private static IllegalStateException notApplied(String taskId, String answer) {
        return new IllegalStateException("the return of the paused task " + taskId + " " + answer);
    }
}
