package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.adapter.git.state.StateJsonDto;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * The {@code state.json} files of a task's own history, read through the one walk {@link
 * TaskStateWalk} (design D20 of model-task-run-aggregate, "What a kept guard is merged against"):
 * what {@link TipRecordedDenials} reads the round records of beside the tip's, since a return
 * empties the round list and the tip then no longer holds the parked round's records.
 *
 * <p>A seam rather than the walk itself, so a spec hands the merge a history built in memory, as
 * {@link BranchTipSource} lets it hand a tip. The read is lazy: nothing is listed until {@link
 * #states} is asked.
 *
 * <p>Implements FR17 of model-task-run-aggregate.
 */
@FunctionalInterface
public interface TaskStateHistory {

    /**
     * The readable state files of the history, oldest first.
     *
     * @return the state files; empty when the history cannot be listed
     */
    Optional<List<StateJsonDto>> states();

    /**
     * The history of {@code taskId} in the clone at {@code cloneDir}: the first-parent line from the
     * task's base commit to its registered commit, the commits that touch {@code state.json}.
     *
     * @param runner the git subprocess runner the walk shares with the rest of the run
     * @param cloneDir the clone to read in
     * @param taskId the tracker's original taskId
     * @return the history, read when it is asked
     */
    static TaskStateHistory of(GitRunner runner, Path cloneDir, String taskId) {
        return () -> TaskStateWalk.statesOfTask(runner, cloneDir, taskId);
    }
}
