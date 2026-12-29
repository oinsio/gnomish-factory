package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.git.ParkDeliveryVerdict;
import com.github.oinsio.gnomish.app.take.TakeResult;
import com.github.oinsio.gnomish.domain.engine.RunChange;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import com.github.oinsio.gnomish.domain.engine.TaskOutcome;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import java.nio.file.Path;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Everything a resumed {@code take} does differently in host and container mode, behind one seam,
 * so that {@link TakeDispositionResume}'s routing table can be written once (design D8 of
 * add-serve-sandbox-lifecycle). Host mode materializes a worktree and salvages leftovers in it;
 * container mode salvages the boxes an earlier tenure left through a helper over their volumes and
 * creates a new box from the branch (design D20 of harden-verification-integrity) — the routing decision above is identical either way, and the two implementations exist so it
 * stays that way by construction rather than by two javadocs promising to mirror each other.
 *
 * <p>An implementation is bound to ONE resume: it carries the pipeline the run advances through,
 * which is why it is absent from every method below.
 *
 * <p>Implements FR1, NFR-R4 of add-serve-sandbox-lifecycle; FR9, FR12, D3 of add-tracker-port.
 *
 * @param <B> the loaded-branch bundle this mechanics produces and consumes
 */
public interface ResumeMechanics<B extends ResumedBranch> {

    /**
     * Locates the task branch for {@code taskId} and loads its {@code task.json} and {@code
     * state.json}, both of one registered commit (design D7 of fix-torn-pair-read).
     *
     * <p>Returns {@code null} — and only ever for this one reason — when the branch tip carries no
     * {@code .gnomish-task/} at all: the shape a {@code Completed} cleanup commit leaves behind
     * (FR15 of add-git-workflow), meaning the work was delivered while the tracker finish never
     * landed. How that absence surfaces is mechanism-specific (a missing file in a materialized
     * worktree, a missing blob in bare objects), which is exactly why the translation into this one
     * shared answer belongs here and not in the routing table (design D8).
     *
     * @throws UsageException if no branch for {@code taskId} exists anywhere
     */
    @Nullable
    B loadBranch(Path cloneDir, String taskId);

    /**
     * Clears the branch's durable "tracker-write pending" marker once a deferred park's tracker
     * write has confirmed (FR10, D10 of add-claim-heartbeat).
     */
    void confirmTerminalWrite(Path cloneDir, B branch);

    /**
     * The cleanup of a delivered branch over this medium — the cleanup commit removing {@code
     * .gnomish-task/} from the tip and the workspace disposal behind it (FR9, FR10 of
     * harden-task-branch-contract) — as the one owner every path cleans through (FR4, design D2 of
     * fix-terminal-receipt-convergence). The mechanics only names the medium's store and disposal;
     * whether and how the cleanup runs is {@link DeliveredCleanup}'s.
     *
     * @return the cleanup over this medium for {@code branch}'s task; never null
     */
    DeliveredCleanup deliveredCleanup(B branch);

    /**
     * Resumes a tip whose outcome is {@code null} — never recorded (process died mid-visit), or
     * cleared by the {@link #approveCheckpoint approval} or the {@link #resumeFrom resumed write}
     * that preceded this call (FR4, FR7 of make-checkpoint-gate-durable): salvages the interrupted
     * round's leftovers — or discards them under the order's {@code discardWork} — and runs the
     * engine once from {@code finalState}. The whole order is passed although the pipeline it
     * carries is also bound into this mechanics (design D4 of introduce-take-order): both are the
     * same startup definition on the resume path.
     */
    TakeResult resumeWithoutDecision(TakeOrder order, B branch, TaskState finalState);

    /**
     * Records the park a gate is owed when the tip holds the gate but not its park — the kill
     * window between the round commit and the park commit (FR4, FR11, design D8 of
     * make-checkpoint-gate-durable): the {@code Paused} outcome commit carrying the pending marker
     * (the park's durable intent), then the medium's delivery fence. No environment is
     * materialized and no stage runs.
     *
     * <p>Implements FR4, FR11 of make-checkpoint-gate-durable.
     *
     * @param paused the park the gate is owed; never null
     * @return the delivery fence's verdict on the recorded park; never null
     */
    ParkDeliveryVerdict recordPark(TakeOrder order, B branch, TaskOutcome.Paused paused);

    /**
     * Opens the gate the branch tip is held at — the <em>approval</em>, the pivot write a returned
     * checkpoint is continued through (FR3, design D2, D6 of make-checkpoint-gate-durable). Applies
     * the approval of the gate the loaded branch records, with the human's reply when one is pending and
     * the order's pinned definition, through {@link CheckpointApproval#approve}. The task run decides the state past
     * the gate inside the write (design D17 of model-task-run-aggregate). That is one commit,
     * landed before any environment is materialized. In container mode the kept box survives the
     * write and the continuation settles it after the commit (design D20 of model-task-run-aggregate),
     * as for {@link #appendDecision}.
     *
     * <p>Implements FR3, FR4 of make-checkpoint-gate-durable; FR10, FR11 of add-signal-transitions.
     *
     * @param reply the last tracker reply since the last acknowledge, recorded as a decision by the
     *     same commit; empty for a bare return
     * @return {@link RunChange.Applied} with the run whose context holds the decision and whose state the
     *     continuation runs from; or {@link RunChange.Mismatched}, with nothing written and a reply
     *     unrecorded, when the law lost the rule of the gate's pending signal or its stage; no other
     *     answer ({@link CheckpointApproval#approve})
     * @throws GateReplyRefusedException when the reply's signal line gives no signal; nothing was
     *     written
     * @throws IllegalStateException when the tip is not at a gate; nothing was written
     * @throws com.github.oinsio.gnomish.app.port.CheckpointApprovalRefusedException when the
     *     repository refuses on the tip; nothing was written
     */
    RunChange approveCheckpoint(TakeOrder order, B branch, Optional<String> reply);

    /**
     * Returns the task with no reply — the <em>resumed write</em> (FR7, design D4, D6 of
     * make-checkpoint-gate-durable): {@code TaskRepository#apply} with {@code ReturnWithoutReply},
     * and the task run decides inside the write what the return changes (design D17 of
     * model-task-run-aggregate). An applied return is one commit, landed before any environment is
     * materialized; a question still asked lands nothing. In container mode the kept box survives
     * the write and the continuation settles it after the commit (design D20), as for {@link
     * #appendDecision}; a return that lands nothing has no continuation and leaves the box as it
     * was.
     *
     * <p>Implements FR7 of make-checkpoint-gate-durable; FR14 of model-task-run-aggregate.
     *
     * @return the answer of the write; never null, never {@code Refused}
     * @throws com.github.oinsio.gnomish.app.port.ResumedWriteRefusedException when the tip records
     *     no outcome; nothing was written
     */
    RunChange resumeFrom(TakeOrder order, B branch);

    /**
     * Returns the task with {@code decisionText} as a human decision — {@code TaskRepository#apply}
     * with {@code ReturnWithReply}, one commit with the attempt-counter reset the task run gives it
     * (FR4; design D17 of model-task-run-aggregate) — the durable intent the tracker acknowledge
     * must never precede (FR12 of harden-task-branch-contract). In container mode no step removes
     * the kept box before the write: the continuation settles it after the commit, through {@code
     * ContainerResumePreparation#prepare} (FR17; design D20 of model-task-run-aggregate).
     *
     * @param finalState the state the tip records; the decision is scoped to the stage its
     *     position names
     * @param definition the task's pinned pipeline, whose rule a reply's signal follows (design D7
     *     of add-signal-transitions)
     * @return the answer of the write; never null, never {@code Refused}
     */
    RunChange appendDecision(
            Path cloneDir, B branch, TaskState finalState, String decisionText, PipelineDefinition definition);

    /**
     * Resumes an {@code ESCALATION} park, or a gate opened with a reply ({@link
     * TakeCheckpointReturn}), from a context and state that already reflect the human's answer — or from the branch's own context when the return itself was the answer: runs the
     * engine once, appending nothing.
     */
    TakeResult resumeDecided(TakeOrder order, B branch, TaskContext context, TaskState resetState);
}
