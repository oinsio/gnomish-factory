package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.branch.ForeignRangeGate;
import com.github.oinsio.gnomish.app.port.git.BranchAdoption;
import com.github.oinsio.gnomish.app.port.git.DeliveredBranchState;
import com.github.oinsio.gnomish.app.port.git.LocalTaskBranch;
import com.github.oinsio.gnomish.app.port.git.RecordedTask;
import com.github.oinsio.gnomish.app.port.git.TaskGit;
import com.github.oinsio.gnomish.app.port.git.TaskRecord;
import com.github.oinsio.gnomish.domain.branch.BranchShape;
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome;
import com.github.oinsio.gnomish.domain.engine.RunState;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;

/**
 * The container-mode counterpart of {@link GitResumeRunner} (FR6, the
 * integration pass of add-sandbox-core): {@code --resume} of a sandboxed task
 * from the branch alone — no worktree exists or is created. Bootstrap locates
 * and reconciles the local branch on refs (the task-branch port) through the same replica-pair
 * reconciler host mode uses — including its claimless gate: {@code run --resume} carries no
 * tracker and so no claim, so a truly diverged pair stops with {@link
 * com.github.oinsio.gnomish.app.port.git.DivergedBranchException} instead of discarding the local
 * line (FR8 of harden-task-branch-contract), exactly as {@link GitResumeRunner#bootstrap} does,
 * reads {@code task.json}/{@code state.json} as bare git objects (FR17), and
 * the outcome switch mirrors the host continuation byte-for-byte (UX2): {@code
 * escalated} resolves the operator's {@code --decision} through the same {@link
 * EscalationResume}; {@code paused} continues without a prompt; {@code null} salvages the interrupted round
 * in-box (or {@code --discard-work} disposes and re-materializes fresh) and
 * continues; {@code completed} lands a cleanup still owed and reports; a tip whose cleanup already
 * landed reports the task done and writes nothing. A snapshot commit found unrecorded at
 * the tip resumes as an interrupted verification — re-verified against exactly
 * that attempt commit, no agent re-run, no attempt burned (FR21, D15). The
 * resume decision is committed factory-side before any environment
 * materializes, so the in-box clone contains it from the start (FR25, D19).
 *
 * <p>Kept in sync with {@link GitResumeRunner}: both bootstrap a resumed task through the same
 * claimless reconciliation — {@code run --resume} holds no claim, so a truly diverged
 * local/origin pair fails closed with {@link
 * com.github.oinsio.gnomish.app.port.git.DivergedBranchException} rather than discarding the
 * local line — and both then dispatch on the branch's recorded {@code task.json} outcome over
 * one closed set, with the same meaning per arm — except that a recorded {@code AwaitingApproval}
 * position takes the {@code paused} arm whatever the outcome says (FR11 of
 * make-checkpoint-gate-durable): {@code null} salvages the interrupted round and
 * continues from the recorded position (honouring {@code --discard-work}), {@code escalated}
 * resolves the {@code --decision} through the same {@link EscalationResume}, {@code paused}
 * lands the approval commit, with the {@code --decision} recorded when one was given, and continues, {@code completed} lands a cleanup still owed through
 * {@link DeliveredCleanup} and reports without another engine run, and {@code
 * aborted} refuses with a usage error naming the kept working copy; a {@code Delivered} tip —
 * named by {@link com.github.oinsio.gnomish.app.port.git.TaskBranchGit#classifyShape}, never by
 * a file probe — prints the {@link CompletedResume} report read from history and writes no
 * commit, and any other envelopeless tip stays an impossible state (the host disposes the
 * worktree its bootstrap materialized over that tip; this side materializes no environment for
 * it); both refuse a {@code
 * --decision} no escalation and no gate can take through {@link ResumeDecisionGuard} before any branch
 * write (FR9 of make-run-headless), and both end a {@code --decision} whose signal line is mistyped at a
 * gate as a usage error, with nothing written (FR10 of add-signal-transitions). Adding or re-meaning an arm on one side alone is the
 * divergence this pair guards against (UX2).
 *
 * <p>Implements FR6, FR17, FR21, FR25 of add-sandbox-core; FR3, FR9 of make-run-headless; FR11 of
 * make-checkpoint-gate-durable; FR4 of fix-terminal-receipt-convergence; FR23 of
 * harden-verification-integrity; FR8 of fix-torn-pair-read.
 */
final class ContainerResumeRunner {

    final RunAssembly assembly;
    private final TaskGit git;
    private final String taskIdMdcKey;
    private final ContainerSupportFactory supportFactory;

    /**
     * The support factory is injected ({@link ContainerSupportFactory}): the composition root binds
     * the real container bundle, daemon-free specs bind one whose environments run over a scripted
     * fake docker CLI; behavior is otherwise identical.
     */
    ContainerResumeRunner(
            RunAssembly assembly, TaskGit git, String taskIdMdcKey, ContainerSupportFactory supportFactory) {
        this.assembly = assembly;
        this.git = git;
        this.taskIdMdcKey = taskIdMdcKey;
        this.supportFactory = supportFactory;
    }

    /**
     * Resumes the sandboxed task named by {@code taskId} to a terminal boundary.
     *
     * @param order the run order: the {@code --dir} clone, the loaded pipeline, the console mode
     *     and {@code --discard-work}; its {@code base} is not read, a resume starts from the branch
     * @param taskId the {@code --resume} taskId, as supplied by the operator
     * @param decision the operator's {@code --decision}, or {@code null} when none was given (design
     *     D2 of make-run-headless)
     *
     * @throws UsageException if no branch for {@code taskId} is found, its last recorded outcome is
     *     Aborted, a {@code decision} was given that nothing recorded can take (FR9), or one whose signal
     *     line is mistyped was given at a gate (FR10 of add-signal-transitions)
     * @throws com.github.oinsio.gnomish.app.branch.BranchQuarantineException if the reconciled
     *     branch is a foreign range (design D28 of harden-verification-integrity)
     */
    void run(RunOrder order, String taskId, @Nullable String decision) {
        Path cloneDir = order.cloneDir();
        PipelineDefinition definition = order.definition();
        // The ref-backend check first, ahead of the first write: a refused clone gets no branch,
        // ref or worktree-registry write (design D4 of own-git-invocation-policy).
        git.branches().requireRefFormat(cloneDir);
        LocalTaskBranch branch =
                switch (git.branches().ensureLocalTaskBranch(cloneDir, taskId)) {
                    case LocalTaskBranch local -> local;
                    case BranchAdoption.Nowhere() ->
                        throw new UsageException("no task branch found for \"" + taskId
                                + "\" — locally, as a remote-tracking ref, or on origin; nothing to resume");
                };
        // The pair as the reconcile left it decides a foreign range, before any push or write
        // (design D28 rule 2 of harden-verification-integrity); the same read names a delivered tip.
        BranchShape shape = ForeignRangeGate.afterReconcile(git.branches(), cloneDir, taskId);
        // Resume-start touchpoint (FR3 of fix-lifecycle-push): the reconcile above brings local up
        // to what origin holds; this pushes origin up to what local holds, delivering a commit an
        // earlier instance recorded but never got pushed. Best-effort, never blocking.
        git.branches().reconcileRemote(cloneDir, taskId, "resume-start");
        // A tip whose cleanup already landed carries no envelope to read: the classifier at the
        // registered commit names it, and the done report comes from history with no environment
        // and no write (FR4 of fix-terminal-receipt-convergence). Every other shape reads on.
        if (shape instanceof BranchShape.Delivered) {
            DeliveredBranchState delivered =
                    CompletedResume.readDelivered(assembly, git.branches(), cloneDir, taskId, decision);
            MDC.put(taskIdMdcKey, delivered.context().taskId());
            CompletedResume.print(assembly, definition, delivered.context(), delivered.finalState());
            return;
        }

        var support = supportFactory.create(cloneDir, taskId, definition, List.of());
        // Both documents of one registered commit (design D7 of fix-torn-pair-read): the switch below
        // decides on the outcome and on the position together.
        RecordedTask recorded = support.readRecordedTask();
        TaskRecord taskJson = recorded.record();
        String recordedTaskId = taskJson.context().taskId();
        MDC.put(taskIdMdcKey, recordedTaskId);
        TaskState state = recorded.stateOrStart(definition);

        RecordedOutcome outcome = taskJson.outcome();
        ResumeDecisionGuard.requireReplyAdmitted(recordedTaskId, outcome, state.position(), decision);
        if (taskJson.run(state).runState() instanceof RunState.AwaitingApproval) {
            // FR11 of make-checkpoint-gate-durable: a gate takes the checkpoint continuation
            // whatever the outcome says, as on the host path.
            try {
                ContainerResumeOutcomes.resumePaused(
                        this, support, order, taskJson, state, Optional.ofNullable(decision));
            } catch (GateReplyRefusedException refused) {
                throw refused.asUsageError(recordedTaskId);
            }
            return;
        }
        if (outcome == null) {
            ContainerResumeOutcomes.resumeFromRecordedPosition(this, support, order, taskJson, state);
            return;
        }
        switch (outcome) {
            case RecordedOutcome.Completed ignored ->
                ContainerResumeOutcomes.reportCompleted(
                        this, DeliveredCleanup.container(git.branches(), support), order, branch, taskJson, state);
            case RecordedOutcome.Escalated ignored ->
                ContainerResumeOutcomes.resumeEscalated(this, support, order, taskJson, state, decision);
            case RecordedOutcome.Paused ignored ->
                ContainerResumeOutcomes.resumePaused(this, support, order, taskJson, state, Optional.empty());
            case RecordedOutcome.Aborted ignored ->
                throw new UsageException("cannot resume task \"" + recordedTaskId
                        + "\": its last recorded outcome is Aborted — inspect the kept task environment and start a"
                        + " new task instead");
        }
    }
}
