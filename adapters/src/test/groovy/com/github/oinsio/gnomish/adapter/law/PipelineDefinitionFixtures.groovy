package com.github.oinsio.gnomish.adapter.law

import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.DecisionsSection
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck

/**
 * Shared test helper for {@link PipelineLawReaderSpec} and {@link GitObjectsPipelineLawReaderSpec}:
 * both build a single-stage {@link PipelineDefinition} around one instructions reference and its
 * judge checks, and need nothing else from the definition to exercise {@link PipelineLawReader} —
 * or, for the decision-rules entry (FR2, D5 of add-decision-arbiter), one arbiter section.
 */
final class PipelineDefinitionFixtures {

    private PipelineDefinitionFixtures() {
    }

    static PipelineDefinition pipeline(StageDefinition... stages) {
        new PipelineDefinition('1', new AutonomyLimits(3), stages as List)
    }

    static StageDefinition stage(String instructionsRef, List<VerifyCheck> checks) {
        new StageDefinition(
                'implement',
                'purpose',
                [],
                [],
                new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'claude-opus', [:]),
                instructionsRef,
                checks,
                new AutonomyLimits(3),
                AdvancementMode.AUTO)
    }

    /** A stage whose {@code decisions:} section names {@code rulesFile} (FR2 of add-decision-arbiter). */
    static StageDefinition arbitratedStage(String instructionsRef, String rulesFile) {
        new StageDefinition(
                'implement',
                'purpose',
                [],
                [],
                new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'claude-opus', [:]),
                instructionsRef,
                [],
                new AutonomyLimits(3),
                AdvancementMode.AUTO,
                false,
                section(rulesFile))
    }

    /** The arbiter section {@link #arbitratedStage} carries, for a law lookup keyed by it. */
    static DecisionsSection section(String rulesFile) {
        new DecisionsSection(
                new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'claude-opus', [:]),
                rulesFile,
                DecisionsSection.DEFAULT_MAX_DECISIONS, DecisionScope.TASK)
    }
}
