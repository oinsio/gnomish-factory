package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.git.PendingVerification;
import com.github.oinsio.gnomish.app.port.run.SandboxRunSupport;
import com.github.oinsio.gnomish.domain.engine.Position;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The one container resume preparation (design D6, FR18 of make-checkpoint-gate-durable): what a
 * sandboxed resume does to the task's box before the engine continues from a recorded position.
 * Every continuation of a tip with no recorded outcome starts with it, after the lifecycle commit
 * that continued the task when there was one, so the live path and the recovery of a kill after
 * that commit are one path (design D20 of model-task-run-aggregate): in {@code run --resume} the
 * interrupted visit ({@link ContainerResumeOutcomes#resumeFromRecordedPosition}), the return ({@link
 * ContainerResumeOutcomes#resumeEscalated}) and the approval ({@link
 * ContainerResumeOutcomes#resumePaused}); in {@code take} the continuation of a tip with no outcome
 * ({@link TakeContainerResumeRunner#resumeWithoutDecision}) and of a decided return ({@link
 * TakeContainerResumeRunner#resumeDecided}). Each then drives the run its own way. No step removes
 * a kept box before a lifecycle write ({@code KeptBoxSettlementBoundarySpec}). It asks for no box (design D11, D20 of harden-verification-integrity):
 * the resumed round gets a box created for it when it opens, an interrupted verification none; the
 * one first box before the engine is the fresh paths' {@link FirstBoxStep}.
 *
 * <p>Stateless, like its neighbours {@link CheckpointApproval} and {@link ContainerResumeOutcomes}:
 * the support it acts on is the per-run bundle of the task being resumed, so it is a per-call
 * argument rather than equipment held across calls.
 *
 * <p>Implements FR18 of make-checkpoint-gate-durable; FR6, FR21 of add-sandbox-core; NFR-R4 of
 * add-serve-sandbox-lifecycle; FR19 of migrate-verify-to-executor-contract.
 */
final class ContainerResumePreparation {

    private ContainerResumePreparation() {}

    /**
     * Prepares the resume in two steps, in order. First the snapshot check: a registered snapshot
     * or pending commit is an interrupted verification (FR21 of add-sandbox-core) — the round is
     * complete on the branch. Then, under {@code --discard-work}, every box of the task is disposed
     * so the next box seeds a fresh clone at the recorded tip — over an interrupted verification
     * through {@link NoSalvageOverVerification#overKeptBoxes}, which releases them unsalvaged and
     * gives their denials the resumed round as carrier (design D16 of fix-egress-denial-channel);
     * otherwise, at a stage or a gate, the boxes an earlier tenure left are settled by {@link
     * NoSalvageOverVerification#overKeptBoxes} — their leftovers salvaged through a helper over each
     * volume only when the register names no interrupted verification — with no live box asked for
     * (design D20 of harden-verification-integrity). The next box is created by the round that
     * opens, at a tip that already carries the salvage (design D11). Past the pipeline's end no
     * round is left whose work a salvage would join, so the boxes are disposed with no salvage when
     * the register names no interrupted verification — their guards read and their unreported
     * denials recorded first — since {@code run}'s completion disposes only a box the run created
     * (design D20 of model-task-run-aggregate, amended).
     *
     * @param support the sandbox run support bound to the task's branch; never null
     * @param discardWork {@code true} for {@code --discard-work}
     * @param position the recorded position the resume starts from; never null
     * @param taskId the task whose leftovers a salvage commits
     * @return the pending verification the drive re-verifies, or {@code null} when the register
     *     names none
     */
    static @Nullable PendingVerification prepare(
            SandboxRunSupport support, boolean discardWork, Position position, String taskId) {
        Optional<PendingVerification> registered = support.pendingVerification();
        if (discardWork) {
            if (registered.isPresent()) {
                // Over an interrupted verification the boxes are released as without the flag, so
                // their guards' denials have the resumed round as carrier and no commit lands on
                // the snapshot (design D16 of fix-egress-denial-channel).
                return NoSalvageOverVerification.overKeptBoxes(support, registered, taskId);
            }
            support.disposeExistingEnvironment();
            return null;
        }
        if (stageToReattach(position) == null) {
            if (registered.isPresent()) {
                return registered.get();
            }
            support.disposeExistingEnvironment();
            return null;
        }
        return NoSalvageOverVerification.overKeptBoxes(support, registered, taskId);
    }

    /**
     * The stage a resume continues from: the stage the position names, and at a gate the {@code
     * manual} stage that passed — the stage whose round the gate's commit recorded (FR1 of
     * make-checkpoint-gate-durable). Past the pipeline's end there is no stage, no box to make and
     * no round whose leftovers a salvage would commit; a kept box is disposed unsalvaged there.
     */
    static @Nullable String stageToReattach(Position position) {
        return switch (position) {
            case Position.AtStage(String stage) -> stage;
            case Position.AwaitingApproval(String gate) -> gate;
            case Position.PipelineEnd() -> null;
        };
    }
}
