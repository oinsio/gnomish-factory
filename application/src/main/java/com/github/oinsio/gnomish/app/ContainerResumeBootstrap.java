package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.git.LocalTaskBranch;
import com.github.oinsio.gnomish.app.port.git.RecordedTask;
import com.github.oinsio.gnomish.app.port.run.SandboxRunSupport;

/**
 * The container-mode {@link ResumedBranch} (FR1 of add-serve-sandbox-lifecycle): the handoff bundle
 * {@link TakeContainerResumeBootstrap#bootstrap} produces once a resumed task's branch is located
 * (no worktree — the read is over bare git objects, {@link SandboxRunSupport#readRecordedTask}) and its
 * {@code task.json}/{@code state.json} loaded, for {@link TakeDispositionResume}'s shared routing
 * table to switch on {@code outcome} without re-deriving any of it. Its host twin is {@link
 * ResumeBootstrap}; what the two add beyond {@link ResumedBranch} — a sandbox bundle here, a
 * worktree there — is reached only through {@link ContainerResumeMechanics}.
 *
 * <p>Implements FR8 of fix-torn-pair-read.
 *
 * @param taskId the tracker's original (un-sanitized) taskId, as supplied to {@code take <ref>}
 * @param recorded the task's two documents, read at one registered commit (design D7 of
 *     fix-torn-pair-read); never null
 * @param support the sandbox run support bound to this task's branch; never null
 * @param branch the task's local branch as the adoption owner answered it (design D10 of
 *     fix-terminal-receipt-convergence); its short name is {@link #branchName()}
 */
record ContainerResumeBootstrap(String taskId, RecordedTask recorded, SandboxRunSupport support, LocalTaskBranch branch)
        implements ResumedBranch {}
