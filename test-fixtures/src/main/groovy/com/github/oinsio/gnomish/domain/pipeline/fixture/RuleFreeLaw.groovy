package com.github.oinsio.gnomish.domain.pipeline.fixture

import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition

/**
 * The pipeline a spec hands a {@code RunCommand.ReturnWithReply} or {@code RunCommand.ArbiterDecided}
 * when its decision gives no signal (design D7 of add-signal-transitions): the task run reads the
 * definition only to look up the rule of a decision's signal, so a decision with none never reaches
 * it, and a law that declares no transition rule names that in the spec. One stage, {@code build},
 * no rules.
 *
 * <p>Test fixture, not production code.
 */
final class RuleFreeLaw {

    private static final AutonomyLimits LIMITS = new AutonomyLimits(1)

    /** A one-stage pipeline that declares no transition rule. */
    static final PipelineDefinition DEFINITION = new PipelineDefinition('1', LIMITS, [
        new StageDefinition('build', 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [], LIMITS, AdvancementMode.AUTO)
    ])

    private RuleFreeLaw() {}
}
