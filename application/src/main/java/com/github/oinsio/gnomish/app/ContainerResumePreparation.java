package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.git.PendingVerification;
import com.github.oinsio.gnomish.app.port.run.SandboxRunSupport;
import com.github.oinsio.gnomish.domain.engine.Position;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The one container resume preparation (design D6, FR18 of make-checkpoint-gate-durable): what a
 * sandboxed resume does to the task's box before the engine continues from a recorded position.
 * Used by both commands — {@code run --resume} ({@link ContainerResumeOutcomes#resumeFromRecordedPosition})
 * and {@code take} ({@link TakeContainerResumeRunner#resumeWithoutDecision}) — each of which then
 * drives the run its own way. The other caller of {@link SandboxRunSupport#reattachFor}, the first
 * box, is the fresh paths' {@link FirstBoxStep} (D22 of add-sandbox-base-image).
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
     * Prepares the resume in three steps, in order. First the snapshot check: a registered snapshot
     * or pending commit is an interrupted verification (FR21 of add-sandbox-core) — the round is
     * complete on the branch. Then, under {@code --discard-work}, every box of the task is disposed
     * so the next box seeds a fresh clone at the recorded tip; otherwise the boxes an earlier tenure
     * left are settled by {@link NoSalvageOverVerification#overKeptBoxes} — their leftovers salvaged
     * through a helper over each volume only when the register names no interrupted verification —
     * with no live box asked for (design D20 of harden-verification-integrity). Last, the first box
     * for the stage of the position is made live, created at a tip that already carries the salvage,
     * so an operator precondition refusal ends the resume with its typed result.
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
            support.disposeExistingEnvironment();
            return registered.orElse(null);
        }
        String stage = stageToReattach(position);
        if (stage == null) {
            return registered.orElse(null);
        }
        PendingVerification pending = NoSalvageOverVerification.overKeptBoxes(support, registered, taskId);
        support.reattachFor(stage);
        return pending;
    }

    /**
     * The stage whose first box a resume makes live: the stage the position names, and at a gate the
     * {@code manual} stage that passed — the box of the stage whose round the gate's commit
     * recorded (FR1 of make-checkpoint-gate-durable). Past the pipeline's end there is no stage, no
     * box to make and no round whose leftovers a salvage would commit.
     */
    static @Nullable String stageToReattach(Position position) {
        return switch (position) {
            case Position.AtStage(String stage) -> stage;
            case Position.AwaitingApproval(String gate) -> gate;
            case Position.PipelineEnd() -> null;
        };
    }
}
