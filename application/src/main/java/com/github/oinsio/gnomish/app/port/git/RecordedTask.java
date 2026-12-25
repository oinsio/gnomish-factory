package com.github.oinsio.gnomish.app.port.git;

import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import java.util.Optional;

/**
 * The two documents of a task, {@code task.json} and {@code state.json}, as <b>one</b> registered
 * commit records them (design D7 of fix-torn-pair-read). A resume decides on both, so both media
 * answer them together, from one reading of the register. Neither port gives {@code task.json}
 * without the state of the same commit, so a resume cannot join documents of two commits.
 *
 * <p>Implements FR8 of fix-torn-pair-read.
 *
 * @param record what {@code task.json} records; never null
 * @param state what {@code state.json} records, or empty when the commit carries no such file; a file
 *     that is there and cannot be read is a failure of the read, never empty
 */
public record RecordedTask(TaskRecord record, Optional<TaskState> state) {

    /**
     * The recorded state, or the start state of {@code definition} when the commit carries no state:
     * a legal shape of a branch, whose task runs its first stage from the start.
     *
     * @param definition the pipeline the resumed run advances through; never null
     * @return the state to resume from; never null
     */
    public TaskState stateOrStart(PipelineDefinition definition) {
        return state.orElseGet(() -> TaskState.atStart(definition));
    }
}
