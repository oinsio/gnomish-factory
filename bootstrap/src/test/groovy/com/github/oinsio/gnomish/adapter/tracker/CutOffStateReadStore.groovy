package com.github.oinsio.gnomish.adapter.tracker

import com.github.oinsio.gnomish.app.port.git.TaskGit
import com.github.oinsio.gnomish.app.port.git.TaskStoreGit
import com.github.oinsio.gnomish.domain.engine.TaskState
import java.nio.file.Path

/**
 * A real task store whose read of the recorded state in the factory clone does not run to its own
 * exit: the read the failure arms take their result's state from ({@code RecordedStateRead}, design
 * D14 of fix-untruthful-operator-reports) throws, as a read cut off would. Every other call, the
 * same read in a task's worktree included, reaches the real store, so the pickup runs as it would.
 * A delegating wrapper rather than a Spock spy because the store under it is {@code final}.
 */
final class CutOffStateReadStore implements TaskStoreGit {

    @Delegate(excludes = ['readRecordedState'])
    private final TaskStoreGit delegate
    private final Path cloneDir

    private CutOffStateReadStore(TaskStoreGit delegate, Path cloneDir) {
        this.delegate = delegate
        this.cloneDir = cloneDir
    }

    /** The real bundle {@code git} with its store's read in {@code cloneDir} cut off. */
    static TaskGit over(TaskGit git, Path cloneDir) {
        new TaskGit(new CutOffStateReadStore(git.store(), cloneDir), git.branches(), git.worktrees(), git.midRoundPush(),
                git.baseRefs(), git.epochs())
    }

    @Override
    Optional<TaskState> readRecordedState(Path worktree, String taskId) {
        if (worktree == cloneDir) {
            throw new IllegalStateException('the read of the recorded state was cut off')
        }
        delegate.readRecordedState(worktree, taskId)
    }
}
