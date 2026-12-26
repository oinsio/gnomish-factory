package com.github.oinsio.gnomish.domain.engine.fake

import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.RunChange
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskRun
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition

/**
 * The task run a spec double of {@code DecisionRound} answers an arbiter's decision from (design
 * D23 of model-task-run-aggregate): built from the spec's task context and its fake {@link
 * InMemoryAttemptPersistence}, it reads the last state that fake recorded, asks {@link
 * TaskRun#handle} what the decision changes, keeps the applied run's context, records its state on
 * the fake and returns the applied run. So no double scripts a state per spec, and none computes
 * the visit a decision opens itself.
 *
 * <p>The run it builds records no outcome, as a live run whose round stopped on a question records
 * none, so the decision is always applied. Test fixture, not production code.
 */
final class InMemoryTaskRun {

    private final InMemoryAttemptPersistence persistence
    private final TaskState initialState
    private TaskContext context

    /**
     * @param context the spec's task context
     * @param persistence the spec's fake persistence, whose last state the decision is applied to
     * @param initialState the state read while the fake recorded none; {@code null} when the spec
     *     always commits a round before a decision, the order the engine keeps
     */
    InMemoryTaskRun(TaskContext context, InMemoryAttemptPersistence persistence, TaskState initialState = null) {
        this.context = context
        this.persistence = persistence
        this.initialState = initialState
    }

    /**
     * Applies the arbiter's {@code decision} to the run the fake holds.
     *
     * @param taskId the task the decision belongs to
     * @param decision the arbiter's decision
     * @param definition the pipeline the run drives, whose rule a decision's signal follows
     * @return the applied run: the decision in its context, the state in a visit opened by it
     */
    TaskRun record(String taskId, Decision decision, PipelineDefinition definition) {
        TaskState state = persistence.lastState ?: initialState
        if (state == null) {
            throw new IllegalStateException("no state recorded for task ${taskId}: a decision follows a committed round")
        }
        def run = new TaskRun(context, state, null, null, false)
        TaskRun applied = (run.handle(new RunCommand.ArbiterDecided(decision, definition)) as RunChange.Applied).run()
        context = applied.context()
        persistence.recorded(applied.state())
        applied
    }

    /** The context the last decision left; the spec's own while none was applied. */
    TaskContext context() {
        context
    }
}
