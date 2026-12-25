package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.git.LocalTaskBranch;
import com.github.oinsio.gnomish.app.port.git.RecordedTask;
import java.nio.file.Path;

/**
 * The handoff bundle {@link TakeResumeBootstrap#bootstrap} produces once a resumed task's branch is
 * located, its worktree materialized, and its {@code task.json} and {@code state.json} loaded and
 * version-gated (FR8, design D9, task 4.6): everything the continuation needs to decide without
 * reading the branch again. Its container twin is {@link ContainerResumeBootstrap}.
 *
 * <p>Implements FR8 of add-git-workflow; FR8 of fix-torn-pair-read.
 *
 * @param taskId the tracker's original (un-sanitized) taskId, as supplied to {@code --resume}
 * @param recorded the task's two documents, read at one registered commit (design D7 of
 *     fix-torn-pair-read); never null
 * @param worktreePath the materialized worktree's absolute path; ready to use as-is
 * @param branch the task's local branch as the adoption owner answered it (design D10 of
 *     fix-terminal-receipt-convergence); its short name is {@link #branchName()}
 */
public record ResumeBootstrap(String taskId, RecordedTask recorded, Path worktreePath, LocalTaskBranch branch)
        implements ResumedBranch {}
