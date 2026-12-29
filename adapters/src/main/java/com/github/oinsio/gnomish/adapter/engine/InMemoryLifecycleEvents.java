package com.github.oinsio.gnomish.adapter.engine;

import com.github.oinsio.gnomish.app.port.LifecycleEvents;
import com.github.oinsio.gnomish.app.port.LifecycleRefusal;
import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome;
import com.github.oinsio.gnomish.domain.engine.RunChange;
import com.github.oinsio.gnomish.domain.engine.RunCommand;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import com.github.oinsio.gnomish.domain.engine.TaskRun;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * The lifecycle events of a run with no task branch, the in-place run, applied in memory (FR14, G2,
 * design D23 of model-task-run-aggregate). Built once per run, beside the run's {@link
 * InMemoryAttemptPersistence}: together the two objects are the run's medium in memory, as the two
 * files are on a branch. The persistence keeps the last state the medium recorded; this class keeps
 * the rest of the run, which is the context, the outcome, the last escalation and the mark.
 *
 * <p>{@link #apply} asks {@link TaskRun#handle}, the rule a branch write asks, on the run the
 * medium holds: the last state recorded (the initial state while nothing was), with what the last
 * applied event kept. An {@link RunChange.Applied} answer is kept, and its state recorded as the
 * last state. {@link RunChange.Unchanged}, {@link RunChange.StillAsked} and {@link RunChange.Mismatched} keep nothing, and a
 * {@link RunChange.Refused} is thrown through {@link LifecycleRefusal#of} and keeps nothing.
 *
 * <p>Crash consistency: no durable step. The memory of an in-place run ends with its process, and
 * that run has no pickup. Locks: none. An in-place run has one thread that writes, the thread the
 * engine runs on, and no other process shares its memory; the fields are volatile so a reader on
 * another thread sees the last write.
 *
 * <p>Implements FR14, G2 of model-task-run-aggregate.
 */
public final class InMemoryLifecycleEvents implements LifecycleEvents {

    private final TaskState initialState;
    private final InMemoryAttemptPersistence medium;
    private volatile TaskContext context;
    private volatile @Nullable RecordedOutcome outcome;
    private volatile @Nullable EscalationReport lastEscalation;
    private volatile boolean trackerWriteOwed;

    /**
     * @param context the task context the run starts with; never null
     * @param initialState the state the run starts from, read while the medium recorded none; never
     *     null
     * @param medium the run's round persistence, which keeps the last state recorded; never null
     */
    public InMemoryLifecycleEvents(TaskContext context, TaskState initialState, InMemoryAttemptPersistence medium) {
        this.context = Objects.requireNonNull(context, "context");
        this.initialState = Objects.requireNonNull(initialState, "initialState");
        this.medium = Objects.requireNonNull(medium, "medium");
    }

    @Override
    public RunChange apply(String taskId, RunCommand command) {
        if (!context.taskId().equals(taskId)) {
            throw new IllegalArgumentException(
                    "this in-place run holds task \"" + context.taskId() + "\", not \"" + taskId + "\"");
        }
        TaskState recorded = medium.lastState();
        TaskRun run = new TaskRun(
                context, recorded != null ? recorded : initialState, outcome, lastEscalation, trackerWriteOwed);
        RunChange change = run.handle(command);
        switch (change) {
            case RunChange.Applied applied -> keep(applied.run());
            case RunChange.Unchanged ignored -> {
                // Nothing changes: the run already records the outcome.
            }
            case RunChange.StillAsked ignored -> {
                // The question is still open: nothing changes.
            }
            case RunChange.Mismatched ignored -> {
                // The gate stays closed: nothing changes.
            }
            case RunChange.Refused(var refusal) -> throw LifecycleRefusal.of(taskId, run, refusal, command);
        }
        return change;
    }

    private void keep(TaskRun applied) {
        context = applied.context();
        outcome = applied.outcome();
        lastEscalation = applied.lastEscalation();
        trackerWriteOwed = applied.trackerWriteOwed();
        medium.recorded(applied.state());
    }
}
