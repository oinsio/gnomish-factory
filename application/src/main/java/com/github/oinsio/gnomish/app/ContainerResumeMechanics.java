package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.git.ParkDeliveryVerdict;
import com.github.oinsio.gnomish.app.take.TakeResult;
import com.github.oinsio.gnomish.domain.engine.RunChange;
import com.github.oinsio.gnomish.domain.engine.RunCommand;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import com.github.oinsio.gnomish.domain.engine.TaskOutcome;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.domain.engine.TrackerWrite;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import java.nio.file.Path;
import org.jspecify.annotations.Nullable;

/**
 * Container-mode {@link ResumeMechanics}: no worktree at all — the branch is read over bare git
 * objects, the boxes an earlier tenure left are salvaged through a helper over their volumes and
 * disposed, never entered again, and the first box is created from the branch (design D20 of
 * harden-verification-integrity), through the {@link
 * com.github.oinsio.gnomish.app.port.run.SandboxRunSupport} bundle {@link
 * TakeContainerResumeRunner} builds (design D8 of add-serve-sandbox-lifecycle).
 *
 * <p>Implements FR1, NFR-R4 of add-serve-sandbox-lifecycle; FR9, FR12, D3 of add-tracker-port; FR3,
 * FR4, FR7 of make-checkpoint-gate-durable (the approval, the resumed write and a gate's owed park
 * go through the bare-object lifecycle repository, before any environment is materialized).
 *
 * @param resumeRunner the sandbox-backed resume machinery; never null
 * @param definition the pipeline this resume advances through; never null
 */
record ContainerResumeMechanics(TakeContainerResumeRunner resumeRunner, PipelineDefinition definition)
        implements ResumeMechanics<ContainerResumeBootstrap> {

    @Override
    public @Nullable ContainerResumeBootstrap loadBranch(Path cloneDir, String taskId) {
        return resumeRunner.bootstrap(cloneDir, taskId, definition);
    }

    @Override
    public TaskState readFinalState(ContainerResumeBootstrap branch) {
        return branch.support().readFinalState();
    }

    @Override
    public void confirmTerminalWrite(Path cloneDir, ContainerResumeBootstrap branch) {
        branch.support().confirmTerminalWrite();
    }

    @Override
    public DeliveredCleanup deliveredCleanup(ContainerResumeBootstrap branch) {
        return resumeRunner.deliveredCleanup(branch);
    }

    @Override
    public TakeResult resumeWithoutDecision(TakeOrder order, ContainerResumeBootstrap branch, TaskState finalState) {
        return resumeRunner.resumeWithoutDecision(order, branch, finalState);
    }

    @Override
    public TaskState approveCheckpoint(TakeOrder order, ContainerResumeBootstrap branch) {
        // No step removes the kept box before this write (design D20 of model-task-run-aggregate):
        // the continuation that follows it, resumeWithoutDecision, settles the box after the commit.
        return CheckpointApproval.approve(
                branch.support().taskRepository(),
                branch.taskId(),
                readFinalState(branch),
                order.run().definition());
    }

    @Override
    public RunChange resumeFrom(TakeOrder order, ContainerResumeBootstrap branch) {
        // As in approveCheckpoint: the continuation settles the kept box after this commit. A
        // return the run answers StillAsked lands no commit and has no continuation, so the box
        // stays as it was (design D20 of model-task-run-aggregate).
        return branch.support().taskRepository().apply(branch.taskId(), new RunCommand.ReturnWithoutReply());
    }

    @Override
    public ParkDeliveryVerdict recordPark(TakeOrder order, ContainerResumeBootstrap branch, TaskOutcome.Paused paused) {
        // The same intent a fresh container park records (TakeContainerEngineExecution), factory-side
        // over bare objects. No delivery fence exists in container mode — the recording push is the
        // repository decorator's, best-effort as every container-mode push is — so the verdict is
        // Delivered.
        branch.support().recordPark(paused, TrackerWrite.OWED);
        return new ParkDeliveryVerdict.Delivered();
    }

    @Override
    public RunChange appendDecision(
            Path cloneDir, ContainerResumeBootstrap branch, TaskState finalState, String decisionText) {
        return resumeRunner.appendDecision(branch, finalState, decisionText);
    }

    @Override
    public TakeResult resumeDecided(
            TakeOrder order, ContainerResumeBootstrap branch, TaskContext context, TaskState resetState) {
        return resumeRunner.resumeDecided(order, branch, context, resetState);
    }
}
