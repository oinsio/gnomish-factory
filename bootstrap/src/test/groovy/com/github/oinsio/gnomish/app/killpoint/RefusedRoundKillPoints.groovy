package com.github.oinsio.gnomish.app.killpoint

import com.github.oinsio.gnomish.app.GateSignals
import com.github.oinsio.gnomish.app.KeptBoxKill
import com.github.oinsio.gnomish.domain.engine.*
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.SignalFindings
import com.github.oinsio.gnomish.domain.pipeline.*
import java.time.Instant

/**
 * A round's own signal a spent limit or the no-progress exit refuses, as two kill-point rows (FR7, FR14, NFR-R2 of
 * add-signal-transitions; design D11, row 14 of its state table): the round's commit records the
 * refusal with the signal's findings, and the pickup is the {@code take} that parks the task. {@link
 * SignalKillPoints#refusedArbiterSignal} is the row of a decision's signal, and {@code
 * RefusedTransitionResumeSpec} raises the same stop twice over an unparked tip.
 */
final class RefusedRoundKillPoints {

    private static final Instant AT = Instant.parse('2026-12-28T09:00:00Z')
    private static final String BUILD = 'build'
    private static final EntryReason BY_STAGE = new EntryReason(GateSignals.PENDING_RULE, SignalSource.STAGE)

    private RefusedRoundKillPoints() {}

    /** {@code build}'s signal leads back to {@code build}, {@code limit} times at most since the last human act. */
    private static PipelineDefinition law(int limit) {
        def gated = GateSignals.law()
        def build = gated.findStage(BUILD)
        new PipelineDefinition('1', build.limits(), [
            GateSignals.stage(build, AdvancementMode.AUTO, [
                new TransitionRule(GateSignals.NEEDS_REVISION, BUILD, [SignalSource.STAGE] as Set, OptionalInt.of(limit), Optional.empty())
            ], null),
            gated.findStage('deploy')
        ], null, [], [], [], TransitionLimits.DEFAULTS)
    }

    /** Row 14; the rule was taken once before the row starts, which is its limit. */
    static KillPointTransition refusedStageSignal(String medium, Closure worldFor) {
        refused(medium, worldFor, 'at a spent limit', 1, 1)
    }

    /** Row 14 for no progress: the rule was taken twice with the same blocking finding, and its limit is far. */
    static KillPointTransition refusedForNoProgress(String medium, Closure worldFor) {
        refused(medium, worldFor, 'that repeats its finding', 5, 2)
    }

    private static KillPointTransition refused(String medium, Closure worldFor, String why, int limit, int taken) {
        def law = law(limit)
        new KillPointTransition(
                name: "${medium} stage's signal ${why} (row 14)",
                steps: [
                    'the round commit with the refused signal'
                ],
                world: {
                    def w = worldFor.call(law) as TakeKillPointWorld
                    taken.times {
                        commitSignalled(medium, w, law)
                    }
                    w
                },
                step: { TakeKillPointWorld w, int index ->
                    commitSignalled(medium, w, law)
                },
                shape: { TakeKillPointWorld w -> w.shape() },
                pickup: { TakeKillPointWorld w -> w.pickUpAfterKill() },
                fingerprint: { TakeKillPointWorld w ->
                    w.fingerprint() + [state: w.tipStateJson(), local: w.subjects()]
                },
                invariant: { TakeKillPointWorld w ->
                    assert w.agentRounds.call() == 0: 'the pickup ran an agent round'
                    def tip = w.tipState()
                    assert tip.position() == new Position.AtStage(BUILD)
                    assert tip.visit() == new StageVisit(taken + 1, VisitOpening.SIGNALLED, Optional.of(BY_STAGE), OptionalInt.empty(), SignalFindings.TWO)
                    assert tip.transitions().sinceHumanAct()*.number() == (2..taken + 1).toList()
                    assert tip.transitions().sinceHumanAct().last() == tip.visit()
                    assert tip.transitions().lifetime() == taken
                    assert tip.refusedTransition() == Optional.of(new RefusedSignal(BY_STAGE, SignalFindings.TWO))
                },
                frozenShapes: ['InProgress'],
                converged: 'Parked')
    }

    private static void commitSignalled(String medium, TakeKillPointWorld world, PipelineDefinition law) {
        def state = signalled(world.tipState(), law)
        if (medium == 'host') {
            world.roundCommit(state)
        } else {
            // The box's fake agent plays a run from the first stage's start, so a round over a spent limit is
            // committed as a closed round leaves it.
            KeptBoxKill.commitRound(world.repoDir, world.taskId, state)
        }
    }

    /** {@code before} with a passed round of {@code build} that gave {@code needs-revision} with two findings. */
    private static TaskState signalled(TaskState before, PipelineDefinition law) {
        def round = AttemptRecords.signalling(AttemptRecords.of(0, AttemptRecord.Result.PASSED, AT, [], ExecutorUsage.none(), [], Stop.none()),
        GateSignals.NEEDS_REVISION)
        before.recordPassAndAdvance(round, SignalFindings.TWO, law.findStage(BUILD), law, ExecutorVersions.none())
    }
}
