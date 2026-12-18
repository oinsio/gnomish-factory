package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.ResumedWriteRefusedException
import com.github.oinsio.gnomish.app.port.TaskRepository
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunChange
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskRun
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.gitobjects.ObjectId

/**
 * A task repository over one held task run, for the specs of the callers of {@code apply} (design
 * D17 of model-task-run-aggregate). {@code apply} asks the run's own {@code handle}, as {@code
 * LifecycleWrite} does for both real repositories: an applied answer replaces the held run and
 * counts one commit, an unchanged or still-asked answer lands nothing, and a refusal is thrown and
 * lands nothing. The real write is specified by {@code LifecycleWriteParitySpec}; every other
 * method of the port is outside what these specs drive and throws.
 */
class RunRepositoryDouble implements TaskRepository {

    /** The run the next {@code apply} reads, as the registered commit would hold it. */
    TaskRun run

    /** Every command applied, in order, refused ones included. */
    final List<RunCommand> commands = []

    /** The commits landed: one per applied answer. */
    int commits = 0

    RunRepositoryDouble(TaskRun run) {
        this.run = run
    }

    /** The run a recorded {@code escalated} outcome leaves on its tip: the report is the last escalation too. */
    static RunRepositoryDouble escalated(TaskOutcome.Escalated escalated) {
        new RunRepositoryDouble(new TaskRun(escalated.finalContext(), escalated.finalState(),
                new RecordedOutcome.Escalated(escalated.report()), escalated.report(), false))
    }

    @Override
    RunChange apply(String taskId, RunCommand command) {
        assert taskId == run.context().taskId()
        commands << command
        RunChange answer = answer(run, taskId, command)
        if (answer instanceof RunChange.Applied) {
            run = (answer as RunChange.Applied).run()
            commits++
        }
        answer
    }

    /**
     * What a write over {@code run} answers {@code command}: the run's own answer, a refusal thrown
     * as the write throws it. For a mocked repository: {@code apply(id, _) >> { String taskId,
     * RunCommand command -> RunRepositoryDouble.answer(run, taskId, command) }}.
     */
    static RunChange answer(TaskRun run, String taskId, RunCommand command) {
        RunChange answer = run.handle(command)
        if (answer instanceof RunChange.Refused) {
            throw new ResumedWriteRefusedException(taskId)
        }
        answer
    }

    @Override
    void createTask(TaskContext context, ObjectId lawCommit, BasePin pin, TaskState initialState) {
        throw new UnsupportedOperationException('createTask')
    }

    @Override
    void appendDecision(String taskId, Decision decision, TaskState resetState) {
        throw new UnsupportedOperationException('appendDecision')
    }

    @Override
    void approveCheckpoint(String taskId, Position.AwaitingApproval gate, TaskState approved) {
        throw new UnsupportedOperationException('approveCheckpoint')
    }

    @Override
    void resumeFrom(String taskId, TaskState reset) {
        throw new UnsupportedOperationException('resumeFrom')
    }

    @Override
    void recordOutcome(String taskId, TaskOutcome outcome, TrackerWrite trackerWrite) {
        throw new UnsupportedOperationException('recordOutcome')
    }
}
