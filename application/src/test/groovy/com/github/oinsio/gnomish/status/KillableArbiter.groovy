package com.github.oinsio.gnomish.status

import com.github.oinsio.gnomish.domain.engine.ConsultOutcome
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskRun
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryTaskRun
import com.github.oinsio.gnomish.domain.engine.port.DecisionRound
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition

/**
 * The decision-round port of {@link ArbiterConsultLineSpec} (NFR-O1 of add-decision-arbiter): it
 * answers each consult with the next scripted outcome, counts consults and recorded decisions, and,
 * while {@link #killOnRecord} is set, dies at the decision append the way a killed process does.
 * A recorded decision is answered through {@link InMemoryTaskRun} over the spec's persistence
 * (design D23 of model-task-run-aggregate).
 */
class KillableArbiter implements DecisionRound {

    /** The process dying inside the decision append: nothing after it runs. */
    static class Kill extends Error {}

    final List<ConsultOutcome> outcomes = []
    int consults
    int recorded
    boolean killOnRecord
    private final InMemoryTaskRun run

    KillableArbiter(TaskContext context, InMemoryAttemptPersistence persistence) {
        this.run = new InMemoryTaskRun(context, persistence)
    }

    @Override
    ConsultOutcome consult(StageExecutor.Request round, Stop.DecisionNeeded request) {
        consults++
        outcomes.remove(0)
    }

    @Override
    TaskRun record(String taskId, Decision decision, PipelineDefinition definition) {
        if (killOnRecord) {
            throw new Kill()
        }
        recorded++
        run.record(taskId, decision, definition)
    }
}
