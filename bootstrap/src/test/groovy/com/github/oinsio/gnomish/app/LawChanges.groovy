package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.domain.engine.EntryReason
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.MismatchCause
import com.github.oinsio.gnomish.domain.engine.PendingSignal
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TransitionCounts
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorDeclaration
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Sandbox
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path

/**
 * The ways a law changes under a recorded task (FR15, design D25 of add-signal-transitions), one
 * constant per cause: the state a run killed before its park left on the branch, the law the operator
 * changed, the law with the change undone, and the report the task parks with.
 */
final class LawChanges {

    private LawChanges() {}

    private static final RuleRef RULE = new RuleRef('build', new Signal('needs-revision'))
    static final String RULE_AT_STAGE = 'a gone rule at a stage'
    static final String RULE_AT_GATE = 'a gone rule at a gate'
    static final String RULE_CLOSED = 'a gate whose rule now allows only a human'
    static final String STALE_STAGE = 'a stale stage'
    static final String STALE_GATE = 'a stale gate'
    static final String VERSION = 'a differing executor version'

    /** What a run killed before its park left on the branch, for each cause. */
    static TaskState recorded(String cause) {
        switch (cause) {
            case RULE_AT_STAGE:
                def visit = new StageVisit(2, VisitOpening.SIGNALLED, Optional.of(new EntryReason(RULE, SignalSource.STAGE)))
                return state(new Position.AtStage('build'), visit, TransitionCounts.recorded([visit], 1))
            case RULE_AT_GATE:
            case RULE_CLOSED:
                return state(new Position.AwaitingApproval('build'), StageVisit.first(), TransitionCounts.none(),
                Optional.of(new PendingSignal(RULE.signal(), SignalSource.STAGE, [])))
            case STALE_GATE:
                return state(new Position.AwaitingApproval('build'), StageVisit.first())
            case VERSION:
                return new TaskState(new Position.AtStage('build'), StageVisit.first(), 0, [], UsageSnapshot.EMPTY,
                new ExecutorVersions([acme: UntrustedText.subprocess('1')]), [], 0)
            default:
                return state(new Position.AtStage('build'), StageVisit.first())
        }
    }

    private static TaskState state(Position position, StageVisit visit, TransitionCounts counts = TransitionCounts.none(),
            Optional<PendingSignal> pending = Optional.empty()) {
        new TaskState(position, visit, 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0, counts, pending, Optional.empty())
    }

    /** The law as the operator left it: what the record rests on is not in it. */
    static PipelineDefinition changed(String cause, ContinuationMedium m) {
        switch (cause) {
            case RULE_AT_STAGE: return ParkPipelines.escalating()
            case RULE_AT_GATE: return ParkPipelines.lastGate()
            case RULE_CLOSED: return ruled(ParkPipelines.lastGate(), SignalSource.HUMAN)
            case STALE_STAGE: return ParkPipelines.escalating('other')
            case STALE_GATE: return ParkPipelines.lastGate('other')
            default: return acme(m.describing('version-2'))
        }
    }

    /** The law with what the record rests on back in it. */
    static PipelineDefinition fixed(String cause, ContinuationMedium m) {
        switch (cause) {
            case RULE_AT_STAGE: return ruled(ParkPipelines.escalating())
            case STALE_STAGE: return ParkPipelines.escalating()
            default: return acme(m.describing('transform-only'))
        }
    }

    private static PipelineDefinition ruled(PipelineDefinition plain, SignalSource source = SignalSource.STAGE) {
        def build = plain.findStage('build')
        new PipelineDefinition('1', build.limits(), [
            new StageDefinition(build.name(), build.purpose(), [], [], build.executor(), build.instructionsRef(), build.verify(), build.limits(),
            build.advancement(), false, null, [
                new TransitionRule(RULE.signal(), 'build', [source] as Set, OptionalInt.empty(), Optional.empty())
            ], Optional.empty())
        ])
    }

    private static PipelineDefinition acme(Path program) {
        def stage = new StageDefinition('build', 'purpose', [], [],
        new StageDefinition.Executor(ExecutorType.PROGRAM, 'model-x', [:], Sandbox.none(), 'acme'),
        'instructions.md', [], new AutonomyLimits(1), AdvancementMode.AUTO)
        new PipelineDefinition('1', new AutonomyLimits(1), [stage], null, [
            new ExecutorDeclaration('acme', ExecutorDeclaration.Type.PROGRAM, [program.toString()], [:], [], [])
        ])
    }

    static EscalationReport report(String cause) {
        switch (cause) {
            case RULE_AT_STAGE:
            case RULE_AT_GATE:
            case RULE_CLOSED:
                return new EscalationReport.PipelineMismatch(new MismatchCause.RuleGone(RULE))
            case VERSION:
                return new EscalationReport.PipelineMismatch(new MismatchCause.ExecutorVersion(
                        UntrustedText.manifest('acme'), UntrustedText.branchDocument('1'), UntrustedText.subprocess('2')))
            default:
                return new EscalationReport.PipelineMismatch(new MismatchCause.StaleStage(UntrustedText.branchDocument('build')))
        }
    }

    /** What the operator reads of each cause. */
    static List<String> names(String cause) {
        switch (cause) {
            case RULE_AT_STAGE:
            case RULE_AT_GATE:
                case RULE_CLOSED: return [
                    'stage build',
                    'signal needs-revision'
                ]
            case VERSION: return [
                'acme',
                'Recorded version:\n1',
                'Current version:\n2'
            ]
            default: return [
                'no longer defined in the pipeline:\nbuild'
            ]
        }
    }
}
