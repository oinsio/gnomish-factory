package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.domain.engine.EntryReason
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageExit
import com.github.oinsio.gnomish.domain.pipeline.TransitionLimits
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import com.github.oinsio.gnomish.status.LoggingEventListener
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport

/**
 * The law and the assertions the flow specs of a human's signal share (FR10 of
 * add-signal-transitions): the main line is {@code implement}, whose {@code plan-invalid} a human may
 * give and whose {@code replan} only the arbiter may, both leading to the side stage {@code
 * revise-plan}. The side stage's one check never passes, so the run that reaches it stops there.
 */
final class HumanSignals {

    static final String REPLY = 'Signal: plan-invalid\nThe plan names a module that is gone.'
    static final RuleRef PLAN_INVALID = new RuleRef('implement', new Signal('plan-invalid'))

    private HumanSignals() {}

    static PipelineDefinition law() {
        def implement = ParkPipelines.asking('implement').findStage('implement')
        def revise = ParkPipelines.escalating('revise-plan').findStage('revise-plan')
        new PipelineDefinition('1', implement.limits(), [
            stage(implement, [
                new TransitionRule(PLAN_INVALID.signal(), 'revise-plan', [SignalSource.HUMAN] as Set, OptionalInt.empty(), Optional.empty()),
                new TransitionRule(new Signal('replan'), 'revise-plan', [SignalSource.ARBITER] as Set, OptionalInt.empty(), Optional.of('plan again'))
            ], null)
        ], null, [], [], [
            stage(revise, [], new StageExit.ToStage('implement'))
        ], TransitionLimits.DEFAULTS)
    }

    private static StageDefinition stage(StageDefinition plain, List<TransitionRule> rules, StageExit exit) {
        new StageDefinition(plain.name(), plain.purpose(), [], [], plain.executor(), plain.instructionsRef(), plain.verify(), plain.limits(),
        AdvancementMode.AUTO, false, null, rules, Optional.ofNullable(exit))
    }

    /** The state of the decision commit: the rule's target, in a visit the human's signal opened, the counts begun again. */
    static boolean moved(TaskState parked, TaskState decided) {
        assert decided.position() == new Position.AtStage('revise-plan')
        assert decided.visit() == new StageVisit(parked.visit().number() + 1, VisitOpening.SIGNALLED, Optional.of(new EntryReason(PLAN_INVALID, SignalSource.HUMAN)), OptionalInt.of(1))
        assert decided.attemptsUsed() == 0
        assert decided.attempts().isEmpty()
        assert decided.transitions().ofRule(PLAN_INVALID) == 1
        assert decided.transitions().task() == 1
        assert decided.transitions().lifetime() == parked.transitions().lifetime() + 1
        true
    }

    /** The lines that say a transition was taken, among those {@code step} writes. */
    static List<String> transitionLines(Closure step) {
        LogCaptureSupport.capture(LoggingEventListener, Level.INFO) {
            step.call()
        }*.formattedMessage.findAll { it.startsWith('transition taken:') }
    }

    static String line(String taskId, int visit) {
        "transition taken: task=${taskId}, stage=implement, signal=plan-invalid, source=human, target=revise-plan, visit=${visit}"
    }
}
