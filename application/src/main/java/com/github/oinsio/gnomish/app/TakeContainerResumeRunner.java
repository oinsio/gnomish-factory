package com.github.oinsio.gnomish.app;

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
 * The container-mode counterpart of {@link TakeResumeRunner} (FR1, NFR-R4 of add-serve-sandbox-
 * lifecycle): resumes a sandboxed {@code take} from the branch alone — the boxes an earlier tenure
 * left salvaged through a helper and disposed, after the lifecycle commit the resume continues from
 * (design D20 of model-task-run-aggregate), the resumed round then given a box created for it
 * from the branch (design D11, D20 of harden-verification-integrity) — in place of {@link TakeResumeRunner}'s worktree materialize, then driving {@link TakeContainerEngineExecution}
 * instead of {@link RunnerOutcomeLoop} ({@code take} never opens a console dialog, design D12).
 *
 * <p>Two resume entry points mirror {@link TakeResumeRunner}'s own two shapes (design D3): {@link
 * #resumeWithoutDecision} for a tip whose outcome is {@code null} — never recorded, or consumed by
 * the approval or the resumed write that preceded the call — no decision involved; {@link #resumeDecided} for an {@code ESCALATION} return or a gate opened with a reply, from a context {@link
 * #appendDecision} has already committed when there was a reply to commit.
 *
 * <p>Kept in sync with {@link TakeResumeRunner}: both resolve the resumed law binding through
 * {@link ResumeLawBinding} (pinned-ref tip resolution) before building their execution tail — the
 * current tip of the pinned base ref, narrow-fetched or read locally, parking or releasing the
 * claim exactly alike on the two failure branches.
 * Neither end decides how a gate opens or an outcome is consumed: {@link #approveCheckpoint} hands the
 * recorded run and the reply to {@link CheckpointApproval}, the one owner for both media, and the
 * resumed write of a return with no reply is {@link ResumeMechanics#resumeFrom} (design D6 of
 * make-checkpoint-gate-durable; design D12 of add-signal-transitions).
 *
 * <p>Implements FR1, NFR-R4 of add-serve-sandbox-lifecycle; FR9, FR12, D3 of add-tracker-port; FR12,
 * D13 of add-base-ref-resolution; FR18 of make-checkpoint-gate-durable; FR18 of
 * supervise-daemon-loops-and-embed-dashboard.
 */
final class TakeContainerResumeRunner {

    private final SlotWiring wiring;
    private final TakeContainerResumeBootstrap resumeBootstrap;

    /**
     * @param wiring the slot's equipment (D2 of introduce-slot-wiring): the task git and container
     *     support seam the bootstrap reads the branch through, the MDC key it binds, and the
     *     assembly, abort fuse, credential names and tenure every engine execution is built with
     */
    TakeContainerResumeRunner(SlotWiring wiring) {
        this.wiring = wiring;
        this.resumeBootstrap =
                new TakeContainerResumeBootstrap(wiring.git(), wiring.containerTakeSupport(), wiring.taskIdMdcKey());
    }

    /**
     * Locates the task branch and loads its bundle over bare git objects.
     *
     * @return the loaded bundle, or {@code null} for a delivered-and-cleaned branch tip (see {@link
     *     TakeContainerResumeBootstrap#bootstrap})
     */
    @Nullable
    ContainerResumeBootstrap bootstrap(Path cloneDir, String taskId, PipelineDefinition definition) {
        return resumeBootstrap.bootstrap(cloneDir, taskId, definition);
    }

    /**
     * Resumes a tip whose outcome is {@code null} — a process that died mid-visit, or a {@code
     * CHECKPOINT}/{@code INFRA} return whose approval or resumed write already landed (FR4, FR7 of
     * make-checkpoint-gate-durable). The snapshot check below therefore runs on every path: no
     * recorded outcome can route around it, and a tip that carried an outcome was a lifecycle
     * commit, never a snapshot, so the write that consumed it hid none (design D4, 6a). A snapshot
     * commit found unrecorded at the branch tip is an interrupted verification (FR21 of
     * add-sandbox-core) — re-verified against exactly that attempt commit, no salvage, no agent
     * re-run; otherwise the uncommitted leftovers of the boxes an earlier tenure left are salvaged
     * through a helper over their volumes and the boxes disposed (design D20 of
     * harden-verification-integrity), or, on {@code --discard-work}, disposed unsalvaged, and the
     * first box is created at the recorded tip. That preparation has one owner, {@link ContainerResumePreparation#prepare},
     * shared with {@code run --resume} (FR18 of make-checkpoint-gate-durable); this runner adds
     * only its own drive, through {@link TakeContainerEngineExecution} instead of {@link
     * ContainerTerminalDrive} (NFR-R4).
     */
    TakeResult resumeWithoutDecision(TakeOrder order, ContainerResumeBootstrap bootstrap, TaskState finalState) {
        var support = bootstrap.support();
        var pending = ContainerResumePreparation.prepare(
                support, order.run().discardWork(), finalState.position(), bootstrap.taskId());
        return ResumeLawBinding.resolve(
                wiring.git().baseRefs(),
                order.run().cloneDir(),
                ResumeLawBinding.pinnedRef(bootstrap.pin(), bootstrap.baseCommit()),
                finalState,
                order.ref(),
                order.tracker(),
                lawBinding -> newExecution(lawBinding)
                        .run(order, support, bootstrap.branch(), bootstrap.context(), finalState, pending));
    }

    /**
     * Resumes an {@code ESCALATION} park whose decision commit, or resumed commit, already landed
     * factory-side over bare git objects before any environment materializes (FR25, D19 of
     * add-sandbox-core — mirroring {@link ContainerResumeOutcomes#resumeEscalated}), then runs the
     * engine once. The boxes an earlier tenure left are settled first, after that commit, by the one
     * preparation {@link #resumeWithoutDecision} runs too, from the state the continuation runs
     * from (design D20 of model-task-run-aggregate).
     */
    TakeResult resumeDecided(
            TakeOrder order, ContainerResumeBootstrap bootstrap, TaskContext context, TaskState resetState) {
        var support = bootstrap.support();
        var pending = ContainerResumePreparation.prepare(
                support, order.run().discardWork(), resetState.position(), bootstrap.taskId());
        return ResumeLawBinding.resolve(
                wiring.git().baseRefs(),
                order.run().cloneDir(),
                ResumeLawBinding.pinnedRef(bootstrap.pin(), bootstrap.baseCommit()),
                resetState,
                order.ref(),
                order.tracker(),
                lawBinding ->
                        newExecution(lawBinding).run(order, support, bootstrap.branch(), context, resetState, pending));
    }

    /**
     * Commits the human's decision to the branch — the durable intent the tracker acknowledge
     * follows (FR12 of harden-task-branch-contract) — as the return with a reply, which the task run
     * applies inside the write (design D17 of model-task-run-aggregate). The kept box that carried the park is left as
     * it was: no step removes it before a lifecycle write, and {@link #resumeDecided} settles it
     * after this commit, so the next round's box is created from a tip that already contains the
     * decision (design D20 of model-task-run-aggregate).
     */
    RunChange appendDecision(
            ContainerResumeBootstrap bootstrap, TaskState finalState, String text, PipelineDefinition definition) {
        var answer = ResumeDecisionCommit.answerFor(
                finalState,
                bootstrap.outcome(),
                bootstrap.context(),
                text,
                definition,
                wiring.assembly().timeEquipment().clock().instant());
        return bootstrap
                .support()
                .taskRepository()
                .apply(bootstrap.taskId(), new RunCommand.ReturnWithReply(answer, definition));
    }

    /**
     * Opens the gate the branch is held at, through {@link CheckpointApproval#approve}: the approval, with
     * the tracker reply {@code reply} recorded by the same commit when there is one (FR3 of
     * make-checkpoint-gate-durable; FR10, FR11 of add-signal-transitions).
     *
     * @return the answer of {@link CheckpointApproval#approve}: applied, or mismatched when the law lost
     *     what the gate needs
     */
    RunChange approveCheckpoint(
            ContainerResumeBootstrap bootstrap, PipelineDefinition definition, Optional<String> reply) {
        return CheckpointApproval.approve(
                bootstrap.support().taskRepository(),
                bootstrap.run(bootstrap.recorded().stateOrStart(definition)),
                definition,
                reply.map(text -> GateReply.fromTracker(
                        text, wiring.assembly().timeEquipment().clock().instant())));
    }

    /**
     * The cleanup of this task's delivered branch over the container medium — the support's store
     * and box disposal (FR4, design D2 of fix-terminal-receipt-convergence).
     */
    DeliveredCleanup deliveredCleanup(ContainerResumeBootstrap bootstrap) {
        return DeliveredCleanup.container(wiring.git().branches(), bootstrap.support());
    }

    // The resume's binding is first known in the resolution's callback, so the run's law opens here
    // (design D8 as amended 2026-12-04 of harden-verification-integrity).
    private TakeContainerEngineExecution newExecution(LawBinding lawBinding) {
        return new TakeContainerEngineExecution(
                wiring.assembly(),
                wiring.git().branches(),
                wiring.git().store(),
                wiring.outcomeDispatch(),
                wiring.credentialEnvVarsToScrub(),
                wiring.tenure().lossFlag(),
                wiring.git().epochs(),
                wiring.assembly().openLaw(lawBinding));
    }
}
