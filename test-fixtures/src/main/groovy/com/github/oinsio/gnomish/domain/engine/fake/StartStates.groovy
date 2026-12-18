package com.github.oinsio.gnomish.domain.engine.fake

import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition

/**
 * The start state of a new task at a named stage, for a spec whose subject is not the pipeline: the
 * state {@link TaskState#atStart(PipelineDefinition, String)} builds, asked of a one-stage pipeline
 * declaring {@code stage}, so the fixture takes its start position from {@code Advancement} like
 * every production start (design D5 of model-task-run-aggregate) and never spells a position itself.
 *
 * <p>Test fixture, not production code.
 */
final class StartStates {

    private static final AutonomyLimits LIMITS = new AutonomyLimits(1)

    private StartStates() {}

    /** The start state at {@code stage}: nothing burned or recorded, in visit 1, opened by the start. */
    static TaskState at(String stage) {
        TaskState.atStart(declaring(stage), stage)
    }

    /** A one-stage pipeline declaring {@code stage}, for a reader that takes the start from a definition. */
    static PipelineDefinition declaring(String stage) {
        new PipelineDefinition('1', LIMITS, [
            new StageDefinition(stage, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
            'instructions.md', [], LIMITS, AdvancementMode.AUTO)
        ])
    }
}
