package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.branch.ForeignRangeGate;
import com.github.oinsio.gnomish.app.port.git.BranchAdoption;
import com.github.oinsio.gnomish.app.port.git.LocalTaskBranch;
import com.github.oinsio.gnomish.app.port.git.TaskGit;
import com.github.oinsio.gnomish.app.port.git.TaskRecord;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.gitobjects.MissingObjectException;
import java.nio.file.Path;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * Locates and loads the resumed task's bundle for container-mode {@code take} (FR1 of
 * add-serve-sandbox-lifecycle): mirrors {@link TakeResumeBootstrap}'s branch-locate/load steps,
 * but over bare git objects — {@link com.github.oinsio.gnomish.app.port.git.TaskBranchGit
 * #ensureLocalTaskBranch} in place of a worktree materialize (the ref-only path container mode
 * already takes for {@code run --resume}, see {@link ContainerResumeRunner}) — and builds the
 * {@link com.github.oinsio.gnomish.app.port.run.SandboxRunSupport} bundle every subsequent
 * container-mode resume step reads and writes through.
 *
 * <p>Kept in sync with {@link TakeResumeBootstrap}: both must require the clone's ref backend
 * ({@code requireRefFormat}), refuse a foreign range through {@link
 * com.github.oinsio.gnomish.app.branch.ForeignRangeGate} after the reconcile, reconcile the remote
 * on resume-start, and build the same resume
 * bundle shape (context, outcome, last escalation, base commit and the durable base pin) from the
 * loaded task record.
 *
 * <p>Implements FR1 of add-serve-sandbox-lifecycle; FR9 of add-tracker-port; FR8 of
 * fix-terminal-receipt-convergence; FR23 of harden-verification-integrity.
 *
 * @param git the task-git capability set: the clone's ref-backend check and branch
 *     reconciliation; never null
 * @param containerTakeSupport the container-dispatch collaborators; never null
 * @param taskIdMdcKey the MDC key set to the branch's recorded taskId once bootstrap succeeds
 */
record TakeContainerResumeBootstrap(TaskGit git, ContainerTakeSupport containerTakeSupport, String taskIdMdcKey) {

    private static final Logger log = LoggerFactory.getLogger(TakeContainerResumeBootstrap.class);

    /**
     * @param cloneDir the project clone; never mutated
     * @param taskId the tracker's original taskId
     * @param definition the loaded pipeline the run advances through; never null
     * @return the loaded bundle, or {@code null} when the reconciled branch tip carries no {@code
     *     .gnomish-task/} at all — the delivered-and-cleaned shape {@link
     *     ResumeMechanics#loadBranch} reports for reconcile (design D8 of add-serve-sandbox-lifecycle)
     * @throws UsageException if no branch for {@code taskId} is found
     * @throws com.github.oinsio.gnomish.app.branch.BranchQuarantineException if the reconciled
     *     branch is a foreign range (design D28 of harden-verification-integrity)
     */
    @Nullable
    ContainerResumeBootstrap bootstrap(Path cloneDir, String taskId, PipelineDefinition definition) {
        // The ref-backend check first, ahead of the first write: a refused clone gets no branch,
        // ref or worktree-registry write (design D4 of own-git-invocation-policy).
        git.branches().requireRefFormat(cloneDir);
        LocalTaskBranch branch =
                switch (git.branches().ensureLocalTaskBranch(cloneDir, taskId)) {
                    case LocalTaskBranch local -> local;
                    case BranchAdoption.Nowhere() -> throw UsageException.branchNotFound(taskId);
                };
        // The pair as the reconcile left it decides a foreign range, before any push or write
        // (design D28 rule 2 of harden-verification-integrity).
        ForeignRangeGate.afterReconcile(git.branches(), cloneDir, taskId);
        // Resume-start touchpoint (FR3 of fix-lifecycle-push): ensureLocalTaskBranch above brings
        // local up to what origin holds; this pushes origin up to what local holds, delivering a
        // commit an earlier instance recorded but never got pushed. Best-effort, never blocking.
        git.branches().reconcileRemote(cloneDir, taskId, "resume-start");

        var support = containerTakeSupport.containerSupportFactory().create(cloneDir, taskId, definition, List.of());
        TaskRecord content;
        try {
            content = support.readTaskJson();
        } catch (MissingObjectException absent) {
            // The branch's own cleanup commit (FR15 of add-git-workflow) removed .gnomish-task/ from
            // the tip on Completed, so the bare-object read finds no blob there. That is the
            // delivered-but-unfinished shape — the work landed, the tracker finish did not — which
            // TakeDispositionResume reconciles as a deferred finish, not a fault. The read is taken
            // after ensureLocalTaskBranch above, so it sees the reconciled tip, never a stale local one.
            log.debug("no task.json at the tip of the branch for {}: delivered and cleaned up", taskId, absent);
            return null;
        }
        MDC.put(taskIdMdcKey, content.context().taskId());
        return new ContainerResumeBootstrap(
                taskId,
                content.context(),
                content.outcome(),
                content.lastEscalation(),
                support,
                branch,
                content.baseCommit(),
                content.trackerWritePending(),
                content.pin());
    }
}
