package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.LifecycleEvents;
import com.github.oinsio.gnomish.app.take.AdvisoryNote;
import com.github.oinsio.gnomish.domain.engine.Decision;
import com.github.oinsio.gnomish.domain.engine.RunChange;
import com.github.oinsio.gnomish.domain.engine.RunCommand;
import com.github.oinsio.gnomish.domain.engine.TaskRun;

/**
 * Where a run records an arbiter's decision, and how it announces it (design D7, D9, D12 of
 * add-decision-arbiter; D17, D23 of model-task-run-aggregate): the event "arbiter decided" applied
 * through the lifecycle port of the run's medium (step 4), then the advisory note (step 5). That is
 * intent before effect, and both come before the next round. On a task branch the port is the task's
 * repository and the write is the decision commit; the in-place run applies the event to the task run
 * it keeps in memory. The {@code take} path announces on the claimed task ({@code
 * TrackerAdvisoryNote}); a {@code run} has no tracker and announces nothing ({@link
 * AdvisoryNote#NONE}).
 *
 * <p>An assembly that attached no log gets {@link #unattached()}, whose {@link #record} refuses: a
 * decided consult on such a run is a wiring fault, and the engine ends the run as aborted rather than
 * continue on a decision no medium records.
 *
 * <p>Implements FR5, FR8, NFR-R1 of add-decision-arbiter; FR14 of model-task-run-aggregate.
 *
 * @param events the lifecycle port of the run's medium; never null
 * @param note the announcement of a recorded decision; never null
 */
public record DecisionLog(LifecycleEvents events, AdvisoryNote note) {

    /** The port of {@link #unattached()}: every event is a wiring fault. */
    private static final LifecycleEvents NONE = (taskId, command) -> {
        throw new IllegalStateException(
                "no decision log is attached to this run, so the decision on task " + taskId + " cannot be recorded");
    };

    /**
     * The log of a run whose assembly attached none (a Local Default of this module, {@code
     * process-invariants.md}): its {@link #record} throws {@link IllegalStateException} and
     * announces nothing.
     *
     * @return the log that refuses every decision; never null
     */
    public static DecisionLog unattached() {
        return new DecisionLog(NONE, AdvisoryNote.NONE);
    }

    /**
     * Applies {@code decision} as the event "arbiter decided", then announces it, and returns the task
     * run the write applied. A failing write throws and nothing is announced; the announcement itself
     * never throws.
     *
     * @param taskId the task the decision belongs to; never blank
     * @param decision the arbiter's decision; never null
     * @return the applied task run, which the answered stage continues from; never null
     * @throws IllegalStateException when the port answers anything but an applied run, which cannot
     *     arise for this event
     */
    public TaskRun record(String taskId, Decision decision) {
        RunChange change = events.apply(taskId, new RunCommand.ArbiterDecided(decision));
        TaskRun applied =
                switch (change) {
                    case RunChange.Applied(var run) -> run;
                    case RunChange.Unchanged ignored -> throw notApplied(taskId, "Unchanged");
                    case RunChange.StillAsked ignored -> throw notApplied(taskId, "StillAsked");
                    case RunChange.Refused ignored -> throw notApplied(taskId, "Refused");
                };
        note.post(taskId);
        return applied;
    }

    private static IllegalStateException notApplied(String taskId, String kind) {
        return new IllegalStateException("an arbiter's decision on task " + taskId + " was answered " + kind);
    }
}
