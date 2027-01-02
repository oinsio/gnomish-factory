package com.github.oinsio.gnomish.app.port;

import com.github.oinsio.gnomish.domain.engine.RunChange;
import com.github.oinsio.gnomish.domain.engine.TaskRun;

/**
 * The one owner of the fact "the write applied the event, or the contract is broken" (design D17
 * and D12 of model-task-run-aggregate): a caller whose event can only be applied or refused, the
 * refusal already thrown by the writer through {@link LifecycleRefusal}, takes the run through
 * {@link #of}, and every other answer of {@link RunChange} is an internal fault. A caller that gives
 * {@link RunChange.StillAsked} or {@link RunChange.Mismatched} a meaning of its own reads the answer itself.
 *
 * <p>Implements FR14 of model-task-run-aggregate.
 */
public final class AppliedRun {

    private AppliedRun() {}

    /**
     * The run the write applied.
     *
     * @param answer what the write answered; never null
     * @param subject the event the answer belongs to, as the fault names it (for example "the return
     *     of task PROJ-1"); never blank
     * @return the run of an {@link RunChange.Applied} answer; never null
     * @throws IllegalStateException for any other answer, naming {@code subject} and what was answered
     */
    public static TaskRun of(RunChange answer, String subject) {
        return switch (answer) {
            case RunChange.Applied(var run) -> run;
            case RunChange.Unchanged ignored -> throw new IllegalStateException(subject + " changed nothing");
            case RunChange.StillAsked ignored -> throw new IllegalStateException(subject + " is still asked");
            case RunChange.Mismatched ignored -> throw new IllegalStateException(subject + " met a pipeline mismatch");
            case RunChange.Refused(var refusal) -> throw new IllegalStateException(subject + " was refused " + refusal);
        };
    }
}
