package com.github.oinsio.gnomish.app.port;

import com.github.oinsio.gnomish.domain.engine.RunChange;
import com.github.oinsio.gnomish.domain.engine.RunCommand;

/**
 * The role through which a run applies a lifecycle event of its task run (FR14, design D17 and D23
 * of model-task-run-aggregate). A run on a task branch applies it through its {@link
 * TaskRepository}, which extends this role and adds the creation of a task; a run with no task
 * branch applies it in memory, where no task is created, since the creation takes a commit and a
 * base pin such a run does not have.
 *
 * <p>Like {@code AttemptPersistence}, this is a strict port: an implementation that cannot record an
 * event throws rather than answer, so the caller never continues on a run nothing records.
 *
 * <p>Implements FR14, G2, G7 of model-task-run-aggregate.
 */
public interface LifecycleEvents {

    /**
     * Applies a lifecycle event of an existing task run (FR14, design D17 of
     * model-task-run-aggregate): the implementation reads the task run its medium records (on a task
     * branch, at the registered commit), asks {@link
     * com.github.oinsio.gnomish.domain.engine.TaskRun#handle} what {@code command} changes, and
     * records the answer over the run it read. The caller hands the event and no state of its own,
     * so a decision is always made on the run the write replaces.
     *
     * <p>The answer is the run's own: {@link RunChange.Applied} was recorded (on a task branch, in one
     * commit); {@link RunChange.Unchanged}, {@link RunChange.StillAsked} and {@link
     * RunChange.Mismatched} recorded nothing. A {@link RunChange.Refused} is never returned: it records nothing and is thrown as the refusal
     * of the event, the exception {@link LifecycleRefusal#of} names.
     *
     * <p>Implements FR14, G7 of model-task-run-aggregate.
     *
     * @param taskId the task whose run the event belongs to; never blank
     * @param command the lifecycle event; never null
     * @return what the event changed; never null and never {@link RunChange.Refused}
     * @throws ResumedWriteRefusedException when the run refuses a return or an arbiter's decision;
     *     nothing was written
     * @throws CheckpointApprovalRefusedException when the run is not at the gate an approval names;
     *     nothing was written
     */
    RunChange apply(String taskId, RunCommand command);
}
