package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.git.ParkDeliveryVerdict;
import com.github.oinsio.gnomish.app.port.git.TaskGit;
import com.github.oinsio.gnomish.app.project.RegisteredClone;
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
 * Host-mode {@link ResumeMechanics}: a materialized worktree in the registered clone's own
 * worktree folder (FR9 of add-project-registry), the task's two documents read at its registered
 * commit (design D7 of fix-torn-pair-read), and salvage through the worktree salvager — the
 * mechanics {@link TakeResumeRunner} already implements, adapted to the shared seam (design D8 of
 * add-serve-sandbox-lifecycle).
 *
 * <p>Implements FR1 of add-serve-sandbox-lifecycle; FR9, FR12, D3 of add-tracker-port; FR3 of
 * harden-task-branch-contract; FR9 of add-project-registry; FR3, FR4, FR7 of make-checkpoint-gate-durable
 * (the approval, the resumed write and a gate's owed park go through the worktree-rooted lifecycle
 * repository).
 *
 * @param resumeRunner the worktree-backed resume machinery; never null
 * @param git the task-git capability set the store reads and marker write go through; never null
 * @param registeredClone the registered clone the task's lifecycle repository is rooted at; never null
 */
record HostResumeMechanics(TakeResumeRunner resumeRunner, TaskGit git, RegisteredClone registeredClone)
        implements ResumeMechanics<ResumeBootstrap> {

    @Override
    public @Nullable ResumeBootstrap loadBranch(Path cloneDir, String taskId) {
        // An empty read is the delivered-but-unfinished shape, not a fault: the branch's own
        // cleanup commit (GitTaskRepository#finishCleanup after a Completed outcome, FR15) removed
        // .gnomish-task/ from the tip entirely — the task record AND the state, in the same commit
        // — so the tip carries no task envelope. Absence travels as a value now, so no cause chain
        // has to be inspected to tell it apart from a fault (design D2 of fix-envelope-medium).
        return resumeRunner.bootstrap(cloneDir, taskId);
    }

    @Override
    public void confirmTerminalWrite(Path cloneDir, ResumeBootstrap branch) {
        git.store().taskRepository(registeredClone).confirmTerminalWrite(branch.taskId());
    }

    @Override
    public DeliveredCleanup deliveredCleanup(ResumeBootstrap branch) {
        return DeliveredCleanup.host(git, registeredClone);
    }

    @Override
    public TakeResult resumeWithoutDecision(TakeOrder order, ResumeBootstrap branch, TaskState finalState) {
        return resumeRunner.resumeWithoutDecision(order, branch, finalState);
    }

    @Override
    public TaskState approveCheckpoint(TakeOrder order, ResumeBootstrap branch) {
        return CheckpointApproval.approve(
                git.store().taskRepository(registeredClone),
                branch.taskId(),
                branch.recorded().stateOrStart(order.run().definition()),
                order.run().definition());
    }

    @Override
    public RunChange resumeFrom(TakeOrder order, ResumeBootstrap branch) {
        return git.store().taskRepository(registeredClone).apply(branch.taskId(), new RunCommand.ReturnWithoutReply());
    }

    @Override
    public ParkDeliveryVerdict recordPark(TakeOrder order, ResumeBootstrap branch, TaskOutcome.Paused paused) {
        // The same intent and fence a fresh park runs (TakeEngineExecution): the outcome commit
        // with the pending marker, then the delivery fence before the tracker announces the park.
        Path cloneDir = order.run().cloneDir();
        GitOutcomeRecorder.recordIntent(
                git, git.store().taskRepository(registeredClone), cloneDir, branch.taskId(), paused, TrackerWrite.OWED);
        return git.branches().fenceParkDelivery(cloneDir, branch.taskId());
    }

    @Override
    public RunChange appendDecision(
            Path cloneDir,
            ResumeBootstrap branch,
            TaskState finalState,
            String decisionText,
            PipelineDefinition definition) {
        return resumeRunner.appendDecision(branch, finalState, decisionText, definition);
    }

    @Override
    public TakeResult resumeDecided(
            TakeOrder order, ResumeBootstrap branch, TaskContext context, TaskState resetState) {
        return resumeRunner.resumeDecided(order, branch, context, resetState);
    }
}
