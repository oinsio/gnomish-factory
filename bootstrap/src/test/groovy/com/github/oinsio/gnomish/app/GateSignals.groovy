package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.EntryReason
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.PendingSignal
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.VerdictAnswer
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageExit
import com.github.oinsio.gnomish.domain.pipeline.TransitionLimits
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import java.time.Instant

/**
 * The law and the assertions the flow specs of a gate's pending signal share (FR11 of
 * add-signal-transitions): the main line is the {@code manual} stage {@code build}, whose {@code
 * needs-revision} leads to the side stage {@code revise}, then {@code deploy}, the exit of {@code
 * build}. So an approval that dropped the signal shows as a visit of {@code deploy}. The one check of
 * {@code revise} never passes, so the run that reaches it stops there.
 */
final class GateSignals {

    /** The one signal the fake agent gives, in {@link #SCENARIO}. */
    static final Signal NEEDS_REVISION = new Signal('needs-revision')
    static final String SCENARIO = 'signal-declared-then-signalless'
    static final String APPROVED = 'gnomish: task approved'
    static final RuleRef PENDING_RULE = new RuleRef('build', NEEDS_REVISION)
    private static final EntryReason REASON = new EntryReason(PENDING_RULE, SignalSource.STAGE)

    private GateSignals() {}

    static PipelineDefinition law() {
        def main = ParkPipelines.pausing('build', 'deploy')
        def build = main.findStage('build')
        new PipelineDefinition('1', build.limits(), [
            stage(build, AdvancementMode.MANUAL, [
                new TransitionRule(NEEDS_REVISION, 'revise', [SignalSource.STAGE] as Set, OptionalInt.empty(), Optional.empty())
            ], null),
            main.findStage('deploy')
        ], null, [], [], [
            stage(ParkPipelines.escalating('revise').findStage('revise'), AdvancementMode.AUTO, [], new StageExit.ToStage('build'))
        ], TransitionLimits.DEFAULTS)
    }

    static StageDefinition stage(StageDefinition plain, AdvancementMode mode, List<TransitionRule> rules, StageExit exit) {
        new StageDefinition(plain.name(), plain.purpose(), [], [], plain.executor(), plain.instructionsRef(), plain.verify(), plain.limits(),
        mode, false, null, rules, Optional.ofNullable(exit))
    }

    /** The state the pass of {@code build} with its signal leaves: at the gate, the signal pending (row 15). */
    static TaskState passed() {
        def round = AttemptRecords.signalling(AttemptRecords.of(0, AttemptRecord.Result.PASSED, Instant.parse('2026-12-27T09:00:00Z'), [],
        ExecutorUsage.none(), [], Stop.none()), NEEDS_REVISION)
        StartStates.at('build').recordPassAndAdvance(round, law().findStage('build'), law(), ExecutorVersions.none())
    }

    /** The gate as the round commit leaves it: the signal recorded, nothing moved and nothing counted. */
    static boolean heldAtGate(TaskState state, List<VerdictAnswer.Result> findings = []) {
        assert state.position() == new Position.AwaitingApproval('build')
        assert state.pendingSignal() == Optional.of(new PendingSignal(NEEDS_REVISION, SignalSource.STAGE, findings))
        assert state.transitions().lifetime() == 0
        true
    }

    /**
     * The state of the approval commit (row 21): the rule's target, in a visit the stage's signal
     * opened, the signal no longer pending, one transition counted, the stage's rounds kept.
     */
    static boolean followed(TaskState gated, TaskState approved, List<VerdictAnswer.Result> findings = []) {
        assert approved.position() == new Position.AtStage('revise')
        assert approved.visit() == new StageVisit(gated.visit().number() + 1, VisitOpening.SIGNALLED, Optional.of(REASON), OptionalInt.empty(), findings)
        assert approved.pendingSignal().isEmpty()
        assert approved.transitions().sinceHumanAct() == [approved.visit()]
        assert approved.transitions().lifetime() == gated.transitions().lifetime() + 1
        assert approved.attempts() == gated.attempts()
        true
    }

    /** The operator line of the transition: the stage gave the signal, the approval only let it take effect. */
    static String line(String taskId, int visit) {
        "transition taken: task=${taskId}, stage=build, signal=needs-revision, source=stage, target=revise, visit=${visit}"
    }
}
