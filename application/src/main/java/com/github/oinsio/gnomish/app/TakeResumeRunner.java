package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.git.TaskGit;
import com.github.oinsio.gnomish.app.project.RegisteredClone;
import com.github.oinsio.gnomish.app.take.TakeResult;
import com.github.oinsio.gnomish.domain.engine.RunChange;
import com.github.oinsio.gnomish.domain.engine.RunCommand;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import java.nio.file.Path;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Resume wiring for {@code take} over the existing git-protocol machinery (design D3, FR9,
 * FR12): reuses {@code TaskBranchLocator}/{@code TaskWorktreeManager}/{@code
 * ReplicaPairReconciler} (adapter-module collaborators, reached only through the {@link TaskGit}
 * port from here) for {@link #bootstrap} — the same branch-locate/narrow-fetch/
 * worktree-materialize/divergence-reconcile steps {@link GitResumeRunner#bootstrap} performs for
 * manual-run {@code --resume} — then drives the engine directly through {@link
 * TakeEngineExecution} instead of {@link RunnerOutcomeLoop}: {@code take} never opens a console
 * dialog (design D12).
 *
 * <p>Two resume entry points mirror the two shapes a park can be resumed from (design D3): {@link
 * #resumeWithoutDecision} for a tip whose outcome is {@code null} — never recorded, or consumed by
 * the approval or the resumed write that preceded the call — no decision involved; {@link
 * #resumeDecided} for an {@code ESCALATION} return or a gate opened with a reply, from a context the caller's
 * {@link #appendDecision} has already committed when there was a reply to commit, from the run
 * that write applied, as {@link EscalationResume#resume} continues from its own (design D17 of
 * model-task-run-aggregate).
 *
 * <p>Kept in sync with {@link TakeContainerResumeRunner}: both resolve the resumed law binding
 * through {@link ResumeLawBinding} (pinned-ref tip resolution) before building their execution
 * tail — the current tip of the pinned base ref, narrow-fetched or read locally, parking or
 * releasing the claim exactly alike on the two failure branches.
 * Neither end decides how a gate opens or an outcome is consumed: {@link #approveCheckpoint} hands the
 * recorded run and the reply to {@link CheckpointApproval}, the one owner for both media, and the
 * resumed write of a return with no reply is {@link ResumeMechanics#resumeFrom} (design D6 of
 * make-checkpoint-gate-durable; design D12 of add-signal-transitions).
 *
 * <p>Implements FR9, FR12, D3 of add-tracker-port; FR12, D13 of add-base-ref-resolution; FR9 of
 * add-project-registry.
 */
final class TakeResumeRunner {

    private final TaskGit git;
    private final RegisteredClone clone;
    private final TakeResumeBootstrap resumeBootstrap;
    private final TakeResumeExecution execution;
    private final RunAssembly assembly;

    /**
     * @param wiring the slot's equipment (D2 of introduce-slot-wiring): the shared engine/ports
     *     assembly reused from the manual-run path (the same {@link
     *     com.github.oinsio.gnomish.domain.engine.EnginePorts} bundle a live run uses, minus the
     *     dialog console take never opens); the task-git capability set the resumed run's store,
     *     branch and worktree operations come from; the registered clone (design D6); the MDC key set
     *     to the branch's recorded taskId once bootstrap succeeds, matching {@link
     *     GitResumeRunner}'s own key; the abort fuse applied when a resumed engine run returns
     *     {@code Aborted} (task 5.3); the tracker adapter's declared credential variable names
     *     (design D17, NFR-S1 of add-tracker-port); and the tenure whose claim-loss flag makes the
     *     round boundary react to a beat-detected loss as a revocation (task 6.3, FR8 of
     *     add-claim-heartbeat) — all forwarded to {@link TakeResumeExecution}
     */
    TakeResumeRunner(SlotWiring wiring) {
        this.git = wiring.git();
        this.clone = wiring.registeredClone();
        this.resumeBootstrap = new TakeResumeBootstrap(git, clone, wiring.taskIdMdcKey());
        this.execution = new TakeResumeExecution(wiring);
        this.assembly = wiring.assembly();
    }

    /**
     * Locates the task branch for {@code taskId} in {@code cloneDir}, materializes its worktree,
     * reconciles local/origin divergence, and loads its {@code task.json} — delegated to {@link
     * TakeResumeBootstrap}, the same steps {@link GitResumeRunner#bootstrap} performs, reused
     * rather than reimplemented.
     *
     * <p>Implements FR9 of add-tracker-port.
     *
     * @param cloneDir the project clone; never mutated
     * @param taskId the tracker's original taskId, as supplied to {@code take --resume}
     * @return the bootstrap bundle, or {@code null} when the branch tip carries no task envelope —
     *     the delivered shape, which {@link HostResumeMechanics#loadBranch} routes on (design D1,
     *     D2 of fix-envelope-medium)
     * @throws UsageException if no branch for {@code taskId} is found
     */
    public @Nullable ResumeBootstrap bootstrap(Path cloneDir, String taskId) {
        return resumeBootstrap.bootstrap(cloneDir, taskId).orElse(null);
    }

    /**
     * Resumes a tip whose outcome is {@code null}: a process that died mid-visit, or a {@code
     * CHECKPOINT}/{@code INFRA} return whose approval or resumed write already landed — so {@code
     * finalState} is exactly what the tip records (FR4, FR7 of make-checkpoint-gate-durable). Settles
     * the interrupted round's leftovers through {@link NoSalvageOverVerification}, exactly as {@link
     * GitResumeContinuation#resumeFromRecordedPosition} does, then runs the engine once, handing it
     * the interrupted verification the register names, if any.
     *
     * <p>Implements FR9 of add-tracker-port; FR19 of migrate-verify-to-executor-contract.
     *
     * @param order the take order being resumed: the clone (never mutated), the pipeline the run
     *     advances through, {@code --discard-work} (true discards
     *     interrupted leftovers instead of salvaging them), and the tracker, task identity and
     *     instance identity for the revocation check wrapped around persistence
     * @param bootstrap the located/materialized bundle from {@link #bootstrap}
     * @param finalState the state to resume from, as the tip records it
     * @return the mapped {@link TakeResult} for the engine run
     */
    public TakeResult resumeWithoutDecision(TakeOrder order, ResumeBootstrap bootstrap, TaskState finalState) {
        var pending = NoSalvageOverVerification.onHost(
                git.worktrees(),
                bootstrap.worktreePath(),
                bootstrap.taskId(),
                order.run().discardWork());
        return execution.run(
                order.run().cloneDir(),
                ResumeLawBinding.pinnedRef(bootstrap.pin(), bootstrap.baseCommit()),
                finalState,
                order.ref(),
                order.tracker(),
                // The owner's answer is the interrupted verification this run re-verifies, never read
                // again downstream (design D22 of migrate-verify-to-executor-contract).
                eng -> eng.run(order, bootstrap, bootstrap.context(), finalState, pending));
    }

    /**
     * Resumes an {@code ESCALATION} park from the run its return applied: the attempt counter reset
     * and the attempt history emptied by the task run inside the write, as for {@link
     * EscalationResume#resume} (design D17 of model-task-run-aggregate), then runs the engine once.
     * The already-collected human reply, when non-blank, is committed by the caller before this is
     * invoked (design D12); a park whose question is not open may resume on the return alone.
     *
     * <p>Implements FR9, FR12, D3, D12 of add-tracker-port. Parameters shared with {@link
     * #resumeWithoutDecision} carry the same meaning there; only the ones specific to a decided
     * resume are documented here.
     *
     * @param context the task context the run continues from — the human's decision included when
     *     one was committed, the branch's own otherwise (design D12)
     * @param resetState the state of the applied return, its attempt counter reset
     * @return the mapped {@link TakeResult} for the engine run
     */
    public TakeResult resumeDecided(
            TakeOrder order, ResumeBootstrap bootstrap, TaskContext context, TaskState resetState) {
        return execution.run(
                order.run().cloneDir(),
                ResumeLawBinding.pinnedRef(bootstrap.pin(), bootstrap.baseCommit()),
                resetState,
                order.ref(),
                order.tracker(),
                eng -> eng.run(order, bootstrap, context, resetState, null));
    }

    /**
     * Commits the human's decision to the branch — the durable intent the tracker acknowledge
     * follows (FR12 of harden-task-branch-contract) — as the return with a reply, which the task run
     * applies inside the write with the attempt-counter reset it implies (FR4; design D17 of
     * model-task-run-aggregate).
     *
     * @return the answer of the write; never null
     */
    RunChange appendDecision(
            ResumeBootstrap bootstrap, TaskState finalState, String text, PipelineDefinition definition) {
        var taskRepository = git.store().taskRepository(clone);
        // FR18 of supervise-daemon-loops-and-embed-dashboard: the decision stamp reads the run
        // assembly's one time source, the root's.
        var answer = ResumeDecisionCommit.answerFor(
                finalState,
                bootstrap.outcome(),
                bootstrap.context(),
                text,
                definition,
                assembly.timeEquipment().clock().instant());
        return taskRepository.apply(bootstrap.taskId(), new RunCommand.ReturnWithReply(answer, definition));
    }

    /**
     * Opens the gate the branch is held at, through {@link CheckpointApproval#approve}: the approval, with
     * the tracker reply {@code reply} recorded by the same commit when there is one (FR3 of
     * make-checkpoint-gate-durable; FR10, FR11 of add-signal-transitions).
     *
     * @return the answer of {@link CheckpointApproval#approve}: applied, or mismatched when the law lost
     *     what the gate needs
     */
    RunChange approveCheckpoint(ResumeBootstrap bootstrap, PipelineDefinition definition, Optional<String> reply) {
        return CheckpointApproval.approve(
                git.store().taskRepository(clone),
                bootstrap.run(bootstrap.recorded().stateOrStart(definition)),
                definition,
                reply.map(text -> GateReply.fromTracker(
                        text, assembly.timeEquipment().clock().instant())));
    }
}
