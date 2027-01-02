package com.github.oinsio.gnomish.domain.pipeline.fixture

import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition

/**
 * A pipeline whose stages a transition rule alone enters (FR2 of add-signal-transitions): the main
 * line is the one plain stage of {@link RuleFreeLaw}, and the stages of the given pipeline are its
 * side stages. A reader that prepares a run for every stage answers the two pipelines alike, so a spec
 * hands it both. Test fixture, not production code.
 */
final class SideStageLaw {

    private SideStageLaw() {}

    /** {@code law} with its main-line stages moved to the side list, everything else kept. */
    static PipelineDefinition aside(PipelineDefinition law) {
        new PipelineDefinition(law.schemaVersion(), law.defaultLimits(), RuleFreeLaw.DEFINITION.stages(), law.tracker(),
                law.executors(), law.protectedGlobs(), law.stages(), law.transitionLimits())
    }
}
