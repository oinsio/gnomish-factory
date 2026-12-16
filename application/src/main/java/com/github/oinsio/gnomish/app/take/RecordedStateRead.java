package com.github.oinsio.gnomish.app.take;

import com.github.oinsio.gnomish.app.port.git.TaskStoreGit;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import java.nio.file.Path;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The failure arms' read of a task's recorded state (design D14 of fix-untruthful-operator-reports,
 * D11 row "RecordedStateRead"): the one source of the state a result of {@link TakeCrashAbort} or
 * {@link TakeQuarantinePark} carries. The model is {@code RecordedRoundsRead}.
 *
 * <p>The read is {@link TaskStoreGit#readRecordedState} run in the factory clone, where the
 * register's ref store lives on both media: the state at the task's registered commit, never a
 * worktree's tip. It needs no worktree, starts no fetch, takes no lock, and re-enters none of the
 * resume or salvage machinery whose failure may be what the arm is reporting ({@code
 * crash-consistency.md}, item 11).
 *
 * <p>It never throws: no register and no state envelope are "none"; a read that failed is "none"
 * and one WARN naming the task, with the failure. A failure arm that failed on its own report would
 * turn the abort or the park it is ending into a second crash.
 *
 * <p>Implements FR16 of fix-untruthful-operator-reports.
 */
public final class RecordedStateRead {

    private static final Logger log = LoggerFactory.getLogger(RecordedStateRead.class);

    private final TaskStoreGit store;

    /** @param store the task store whose recorded state is read; never null */
    public RecordedStateRead(TaskStoreGit store) {
        this.store = store;
    }

    /**
     * Reads the state {@code taskId}'s registered commit records.
     *
     * @param cloneDir the factory clone the task branch and its register live in; never null
     * @param taskId the tracker's original taskId, naming the register; never null
     * @return the recorded state, or null when the task has no register, its registered commit
     *     carries no state envelope, or the read failed
     */
    public @Nullable TaskState read(Path cloneDir, String taskId) {
        try {
            return store.readRecordedState(cloneDir, taskId).orElse(null);
        } catch (RuntimeException failure) {
            log.warn(
                    OperatorEvent.SUMMARY_STATE_UNREADABLE.head()
                            + "the recorded state of task {} could not be read, so its result names no stage"
                            + " and no usage",
                    taskId,
                    failure);
            return null;
        }
    }
}
