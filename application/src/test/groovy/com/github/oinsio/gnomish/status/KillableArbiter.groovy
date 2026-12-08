package com.github.oinsio.gnomish.status

import com.github.oinsio.gnomish.domain.engine.ConsultOutcome
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.port.DecisionRound
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor

/**
 * The decision-round port of {@link ArbiterConsultLineSpec} (NFR-O1 of add-decision-arbiter): it
 * answers each consult with the next scripted outcome, counts consults and recorded decisions, and,
 * while {@link #killOnRecord} is set, dies at the decision append the way a killed process does.
 */
class KillableArbiter implements DecisionRound {

    /** The process dying inside the decision append: nothing after it runs. */
    static class Kill extends Error {}

    final List<ConsultOutcome> outcomes = []
    int consults
    int recorded
    boolean killOnRecord

    @Override
    ConsultOutcome consult(StageExecutor.Request round, Stop.DecisionNeeded request) {
        consults++
        outcomes.remove(0)
    }

    @Override
    void record(String taskId, Decision decision, TaskState reset) {
        if (killOnRecord) {
            throw new Kill()
        }
        recorded++
    }
}
