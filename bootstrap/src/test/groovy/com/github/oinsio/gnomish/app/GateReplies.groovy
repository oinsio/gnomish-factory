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
import com.github.oinsio.gnomish.domain.pipeline.StageExit
import com.github.oinsio.gnomish.domain.pipeline.TransitionLimits
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport

/**
 * The law, the replies and the assertions the flow specs of a reply at a gate share (FR10, FR11 of
 * add-signal-transitions, task 7.5). The law is {@link GateSignals}' with one rule more: at the gate of
 * {@code build} a human may give {@code plan-invalid}, which leads to the side stage {@code rethink}.
 * So the three ways out of the gate end at three stages: the exit at {@code deploy}, the pending
 * signal's rule at {@code revise}, the human's rule at {@code rethink}.
 */
final class GateReplies {

    static final String GO_ON = 'Looks good.\nKeep the index as it is.'
    static final String SEND_BACK = 'Signal: plan-invalid\nThe plan names a module that is gone.'
    static final String MISTYPED = 'Signal:plan-invalid\nThe plan names a module that is gone.'
    static final RuleRef PLAN_INVALID = new RuleRef('build', new Signal('plan-invalid'))

    private GateReplies() {}

    static PipelineDefinition law() {
        def gate = GateSignals.law()
        def build = gate.findStage('build')
        new PipelineDefinition('1', build.limits(), [
            GateSignals.stage(build, AdvancementMode.MANUAL, build.transitionRules() + [
                new TransitionRule(PLAN_INVALID.signal(), 'rethink', [SignalSource.HUMAN] as Set, OptionalInt.empty(), Optional.empty())
            ], null),
            gate.findStage('deploy')
        ], null, [], [], gate.sideStages() + [
            GateSignals.stage(ParkPipelines.escalating('rethink').findStage('rethink'), AdvancementMode.AUTO, [], new StageExit.ToStage('build'))
        ], TransitionLimits.DEFAULTS)
    }

    /** {@link #law} after the operator removed the rule of the pending signal: only the human's rule is left at the gate. */
    static PipelineDefinition pendingRuleGone() {
        def whole = law()
        def build = whole.findStage('build')
        new PipelineDefinition('1', build.limits(), [
            GateSignals.stage(build, AdvancementMode.MANUAL, build.transitionRules().findAll {
                it.signal() == PLAN_INVALID.signal()
            }, null),
            whole.findStage('deploy')
        ], null, [], [], whole.sideStages(), TransitionLimits.DEFAULTS)
    }

    /** A law the gate's stage left altogether. */
    static PipelineDefinition stageGone() {
        ParkPipelines.lastGate('other')
    }

    /** The state of the approval commit of a gate with nothing pending (row 21): the exit, in a visit the approval opened. */
    static boolean approved(TaskState gated, TaskState landed) {
        assert landed.position() == new Position.AtStage('deploy')
        assert landed.visit() == new StageVisit(gated.visit().number() + 1, VisitOpening.APPROVED)
        assert landed.transitions().task() == 0
        assert landed.transitions().lifetime() == gated.transitions().lifetime()
        assert landed.attempts() == gated.attempts()
        true
    }

    /** The state of the decision commit of a reply that gives a signal (row 22): the human's rule won over the pending one. */
    static boolean sentBack(TaskState gated, TaskState landed) {
        assert landed.position() == new Position.AtStage('rethink')
        assert landed.visit() == new StageVisit(gated.visit().number() + 1, VisitOpening.SIGNALLED, Optional.of(new EntryReason(PLAN_INVALID, SignalSource.HUMAN)), OptionalInt.of(1))
        assert landed.pendingSignal().isEmpty()
        assert landed.transitions().sinceHumanAct() == [landed.visit()]
        assert landed.transitions().lifetime() == gated.transitions().lifetime() + 1
        true
    }

    /** The operator line of a human's signal at the gate. */
    static String line(String taskId, int visit) {
        "transition taken: task=${taskId}, stage=build, signal=plan-invalid, source=human, target=rethink, visit=${visit}"
    }

    /**
     * Every warning of the factory {@code step} writes, whatever class writes it. A daemon worker's lines
     * are left out, told by the {@code component} they carry: a worker another spec started in this JVM
     * may still be running, and {@code step} starts none.
     */
    static List<String> warnings(Closure step) {
        def logs = LogCaptureSupport.attach('com.github.oinsio.gnomish')
        try {
            step.call()
            return logs.list.findAll {
                it.level.isGreaterOrEqual(Level.WARN) && !it.MDCPropertyMap['component']
            }*.formattedMessage
        } finally {
            logs.detach()
        }
    }
}
