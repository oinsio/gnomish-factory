package com.github.oinsio.gnomish.domain.engine.fake

import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition

/**
 * The pipeline a pass is recorded against, for a spec whose subject is not the pipeline. The pass
 * transition of {@code TaskState} takes the stage that passed and the pipeline, and asks {@code
 * Advancement} where the pass leaves the task (design D6 of model-task-run-aggregate), so a spec
 * names the pipeline and never the position: {@code auto('build', 'test')} leaves a pass of {@code
 * build} at {@code test} and a pass of {@code test} at the pipeline end; {@code gated('release')}
 * leaves a pass of {@code release} at its gate.
 *
 * <p>Test fixture, not production code.
 */
final class PassPipelines {

    private static final AutonomyLimits LIMITS = new AutonomyLimits(1)

    private PassPipelines() {}

    /** A pipeline of {@code auto} stages in the given order. */
    static PipelineDefinition auto(String... stages) {
        new PipelineDefinition('1', LIMITS, stages.collect {
            stage(it, AdvancementMode.AUTO)
        })
    }

    /** A pipeline of {@code auto} stages that ends with the {@code manual} stage {@code gate}. */
    static PipelineDefinition gated(String gate, String... before) {
        new PipelineDefinition('1', LIMITS,
                before.collect {
                    stage(it, AdvancementMode.AUTO)
                } + [
                    stage(gate, AdvancementMode.MANUAL)
                ])
    }

    /** The stage {@code name} of {@code definition}; fails when the pipeline declares none of that name. */
    static StageDefinition stageOf(PipelineDefinition definition, String name) {
        def stage = definition.findStage(name)
        if (stage == null) {
            throw new IllegalArgumentException("the fixture pipeline declares no stage named '${name}'")
        }
        stage
    }

    private static StageDefinition stage(String name, AdvancementMode mode) {
        new StageDefinition(name, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [], LIMITS, mode)
    }
}
