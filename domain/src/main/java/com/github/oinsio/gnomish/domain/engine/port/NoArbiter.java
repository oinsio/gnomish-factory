package com.github.oinsio.gnomish.domain.engine.port;

import com.github.oinsio.gnomish.domain.engine.ConsultOutcome;
import com.github.oinsio.gnomish.domain.engine.Decision;
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage;
import com.github.oinsio.gnomish.domain.engine.Stop;
import com.github.oinsio.gnomish.domain.engine.TaskRun;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;

/**
 * The {@link DecisionRound} of a run with no arbiter, {@link DecisionRound#none()}: it consults
 * nobody, and having decided nothing it has nothing to record.
 *
 * <p>Implements FR4 of add-decision-arbiter.
 */
final class NoArbiter implements DecisionRound {

    static final NoArbiter INSTANCE = new NoArbiter();

    private NoArbiter() {}

    @Override
    public ConsultOutcome consult(StageExecutor.Request round, Stop.DecisionNeeded request) {
        return new ConsultOutcome.CannotConsult(UntrustedText.factory(NO_ARBITER), ExecutorUsage.none(), List.of());
    }

    @Override
    public TaskRun record(String taskId, Decision decision, PipelineDefinition definition) {
        throw new IllegalStateException("no arbiter is bound to this run, so no consult decided anything to record");
    }
}
