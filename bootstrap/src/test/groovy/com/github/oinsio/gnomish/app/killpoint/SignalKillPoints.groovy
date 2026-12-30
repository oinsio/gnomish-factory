package com.github.oinsio.gnomish.app.killpoint

import com.github.oinsio.gnomish.app.GateSignals
import com.github.oinsio.gnomish.app.KeptBoxKill
import com.github.oinsio.gnomish.app.ParkPipelines
import com.github.oinsio.gnomish.domain.engine.*
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.*
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant

/**
 * The transitions a round leads to with no human in between, as kill-point rows (FR6, NFR-R1, NFR-R2 of
 * add-signal-transitions; design D7): a stage's signal, whose round commit is the whole transition (row
 * 13), and an arbiter's choice of a rule's option, whose asking round and decision are two commits (row
 * 17), or are refused by a spent limit (row 18). {@link SignalRow} holds the pickup.
 */
final class SignalKillPoints {

    private static final Instant AT = Instant.parse('2026-12-28T09:00:00Z')
    private static final String BUILD = 'build'
    private static final Signal REPLAN = new Signal('replan')
    private static final EntryReason BY_ARBITER = new EntryReason(new RuleRef(BUILD, REPLAN), SignalSource.ARBITER)
    private static final EntryReason BY_STAGE = new EntryReason(GateSignals.PENDING_RULE, SignalSource.STAGE)
    private static final String CHOICE = 'plan again\n\nRationale: rule 1'

    private SignalKillPoints() {}

    /**
     * {@code build} runs on by itself: its own signal and, by default, the arbiter's lead to {@code
     * revise}, its exit to {@code deploy}, so a signal that was lost shows as a visit of {@code deploy}.
     */
    static PipelineDefinition law(String replanTarget = 'revise', Integer limit = null) {
        def gated = GateSignals.law()
        def build = gated.findStage(BUILD)
        new PipelineDefinition('1', build.limits(), [
            GateSignals.stage(build, AdvancementMode.AUTO, build.transitionRules() + [
                new TransitionRule(REPLAN, replanTarget, [SignalSource.ARBITER] as Set, limit == null ? OptionalInt.empty() : OptionalInt.of(limit), Optional.of('plan again'))
            ], null),
            gated.findStage('deploy')
        ], null, [], [], gated.sideStages(), TransitionLimits.DEFAULTS)
    }

    /** Row 13. */
    static KillPointTransition stageSignal(String medium, Closure worldFor) {
        new SignalRow(
                name: "${medium} stage's signal (row 13)",
                steps: ['the round commit'],
                world: { worldFor.call(law()) },
                step: { TakeKillPointWorld w, int index ->
                    w.roundCommit(signalled())
                },
                frozen: ['InProgress'],
                converged: ['InProgress'],
                target: 'revise',
                moved: SignalKillPoints.&movedByStage).transition()
    }

    /** Row 17. */
    static KillPointTransition arbiterSignal(String medium, Closure worldFor) {
        new SignalRow(
                name: "${medium} arbiter's signal (row 17)",
                steps: [
                    'the asking round commit with the decided consult',
                    'the decision commit',
                ],
                world: { worldFor.call(law()) },
                step: { TakeKillPointWorld w, int index ->
                    arbiterStep(medium, w, index)
                },
                frozen: ['InProgress', 'Answered'],
                converged: ['Answered', 'Answered'],
                target: 'revise',
                decisions: [CHOICE],
                moved: SignalKillPoints.&movedByArbiter).transition()
    }

    /**
     * Row 18: a rule back to its own stage with the limit 1, taken once before the row starts. No round
     * is left to open, so the pickup is the {@code take} that parks the task, and a parked task is taken
     * by nobody. {@code ArbiterSignalResumeSpec} raises the same stop twice over an unparked tip.
     */
    static KillPointTransition refusedArbiterSignal(String medium, Closure worldFor) {
        new KillPointTransition(
                name: "${medium} arbiter's signal at a spent limit (row 18)",
                steps: [
                    'the asking round commit with the decided consult',
                    'the decision commit with the refused signal',
                ],
                world: {
                    def w = worldFor.call(law(BUILD, 1)) as TakeKillPointWorld
                    (0..1).each { arbiterStep(medium, w, it) }
                    w
                },
                step: { TakeKillPointWorld w, int index ->
                    arbiterStep(medium, w, index)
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
                    assert tip.visit() == new StageVisit(2, VisitOpening.SIGNALLED, Optional.of(BY_ARBITER), OptionalInt.of(1))
                    assert tip.transitions().sinceHumanAct() == [tip.visit()]
                    assert tip.transitions().lifetime() == 1
                    assert tip.refusedTransition() == Optional.of(new RefusedSignal(BY_ARBITER, []))
                    assert w.tipTask().decisions()*.body() == [CHOICE, CHOICE]
                },
                frozenShapes: ['InProgress', 'InProgress'],
                converged: 'Parked')
    }

    private static void arbiterStep(String medium, TakeKillPointWorld world, int index) {
        if (index == 1) {
            def stop = world.tipState().attempts().last().stop() as Stop.DecisionNeeded
            assert world.store.apply(world.taskId, new RunCommand.ArbiterDecided(DecisionBuilder.consulted(BUILD, stop).get(), world.definition)) instanceof RunChange.Applied
        } else if (medium == 'host') {
            world.roundCommit(asked(world))
        } else {
            // The box's fake agent records no consult, so the asking round is committed as a closed round leaves it.
            KeptBoxKill.commitRound(world.repoDir, world.taskId, asked(world))
        }
    }

    /** The asking round of {@code build} on the tip's state, its arbiter having chosen the law's option. */
    private static TaskState asked(TakeKillPointWorld world) {
        def request = new Stop.DecisionNeeded(UntrustedText.agent('go on?'), ConsultOptions.ofGnome([
            UntrustedText.agent('keep it')
        ])).offeredAt(world.definition.findStage(BUILD))
        def stop = request.consulted(new RecordedConsult('claude', DecisionScope.TASK, AT,
                new RecordedConsult.Decided(request.options().law().first(), UntrustedText.agent('rule 1')), []))
        def round = AttemptRecords.identified(world.taskId, BUILD, AttemptRecords.TOKEN, 0, AttemptRecord.Result.DECISION_NEEDED, AT, [],
        ExecutorUsage.none(), [], request).consulted(Participants.decision('claude', ExecutorUsage.none()), stop)
        world.tipState().recordConsultedRound(round, ExecutorVersions.none())
    }

    /** The passed round of {@code build} that gave {@code needs-revision}. */
    static TaskState signalled() {
        def round = AttemptRecords.signalling(AttemptRecords.of(0, AttemptRecord.Result.PASSED, AT, [], ExecutorUsage.none(), [], Stop.none()),
        GateSignals.NEEDS_REVISION)
        StartStates.at(BUILD).recordPassAndAdvance(round, law().findStage(BUILD), law(), ExecutorVersions.none())
    }

    private static boolean movedByStage(TaskState before, TaskState after) {
        assert after.attempts().size() == before.attempts().size() + 1: 'the round and the move are not one commit'
        assert after.attempts().last().signal() == Optional.of(GateSignals.NEEDS_REVISION)
        opened(before, after, BY_STAGE, OptionalInt.empty())
    }

    private static boolean movedByArbiter(TaskState before, TaskState after) {
        assert after.attempts().isEmpty()
        opened(before, after, BY_ARBITER, OptionalInt.of(1))
    }

    private static boolean opened(TaskState before, TaskState after, EntryReason reason, OptionalInt decision) {
        assert before.transitions().lifetime() == 0
        assert after.visit() == new StageVisit(before.visit().number() + 1, VisitOpening.SIGNALLED, Optional.of(reason), decision)
        assert after.transitions().sinceHumanAct() == [after.visit()]
        assert after.transitions().ofRule(reason.rule()) == 1
        assert after.transitions().task() == 1
        assert after.transitions().lifetime() == 1
        true
    }
}
