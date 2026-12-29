package com.github.oinsio.gnomish.app.killpoint

import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper
import com.github.oinsio.gnomish.domain.engine.*
import com.github.oinsio.gnomish.domain.engine.ConsultOption
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.*
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant

/**
 * The consult of an arbiter as kill-point table rows (NFR-R1 of add-decision-arbiter, design D12 as
 * amended 2026-12-07), host medium: a round that asks a stage with an arbiter lands 3. the asking
 * round's commit — the round, its {@code decision} participant entry, the recorded consult on its
 * stop and the stage's consult count, together — and 4. the decision commit with the attempt reset,
 * the count carried. The host has no step 1: its round is one worktree commit, with no snapshot
 * before it (D10 of make-checkpoint-gate-durable), so the window after the consult (step 2, not
 * durable) freezes the shape the round started from.
 *
 * <p>The pickup is the engine's resume from the tip, {@link ArbiterResumePickup}, which also tallies
 * what it consulted and ran for the rows' invariants. The tracker note of step 5 is {@link
 * ArbiterNoteKillPoints}'s row (task 6.1).
 */
final class ArbiterKillPoints {

    static final String STAGE = 'build'

    static final String REASON = 'no rule covers the endpoint'

    static final Instant AT = Instant.parse('2026-12-07T09:00:00Z')

    static final Stop.DecisionNeeded REQUEST = new Stop.DecisionNeeded(UntrustedText.agent('keep the endpoint?'), ConsultOptions.ofGnome([
        UntrustedText.agent('keep it'),
        UntrustedText.agent('remove it')
    ]))

    private ArbiterKillPoints() {}

    /**
     * A consult that decided: killed after the consult, after the asking round's commit, and after
     * the decision commit, each pickup converging to the gate the next round reaches.
     *
     * @param worldFor {@code (PipelineDefinition) -> TakeKillPointWorld}: a fresh host task
     */
    static KillPointTransition decided(Closure worldFor) {
        def pickup = new ArbiterResumePickup()
        new KillPointTransition(
                name: 'host arbiter consult that decided',
                steps: [
                    'the consult (nothing durable: the host round has no snapshot commit)',
                    'the asking round commit with the decided consult and the count',
                    'the decision commit with its attempt reset',
                ],
                world: { fresh(worldFor, pickup) },
                step: { TakeKillPointWorld w, int index ->
                    decidedStep(w, index)
                },
                shape: { TakeKillPointWorld w -> w.shape() },
                pickup: { TakeKillPointWorld w -> pickup.run(w) },
                fingerprint: { TakeKillPointWorld w ->
                    w.fingerprint() + [state: w.tipStateJson()]
                },
                invariant: { TakeKillPointWorld w ->
                    // Only the window before the asking round's commit consults again (NFR-C1).
                    int consulted = pickup.frozen == 'Created' ? 1 : 0
                    assert pickup.consults == consulted: "the pickup consulted ${pickup.consults} times"
                    assert pickup.gnomeRounds == consulted + 1: 'the next round did not run once'
                    assert w.tipTask().decisions()*.body() == [
                        'keep it\n\nRationale: rule 1'
                    ]: 'the decision was not recorded once'
                    assert pickup.resets.every {
                        it.consultsUsed() == 1 && it.attempts().isEmpty()
                    }:
                    'the decision commit did not carry the count as recorded'
                    // D17, D23 of model-task-run-aggregate: the run continues from what the commit records.
                    assert pickup.appliedAsRecorded.every(): 'the run applied is not the run the decision commit records'
                    assert pickup.roundDecisions.last() == TaskJsonMapper.fromDto(w.tipTask()).context().decisions():
                    'the next round did not run from the decisions the commit records'
                    assert pickup.outcome instanceof TaskOutcome.Paused: "the stage did not continue: ${pickup.outcome}"
                },
                frozenShapes: [
                    'Created',
                    'InProgress',
                    'Answered'
                ],
                converged: 'AwaitingApproval')
    }

    /**
     * A consult that could not decide, its park lost: the pickup consults nothing, runs no round and
     * parks with the arbiter's reason in the report's consult history.
     */
    static KillPointTransition undecided(Closure worldFor) {
        def pickup = new ArbiterResumePickup()
        new KillPointTransition(
                name: 'host arbiter consult that could not decide',
                steps: [
                    'the asking round commit with the undecided consult and the count'
                ],
                world: { fresh(worldFor, pickup) },
                step: { TakeKillPointWorld w, int index ->
                    w.roundCommit(asked(w.taskId, new RecordedConsult.CannotDecide(UntrustedText.agent(REASON))))
                },
                shape: { TakeKillPointWorld w -> w.shape() },
                pickup: { TakeKillPointWorld w -> pickup.run(w) },
                fingerprint: { TakeKillPointWorld w ->
                    w.fingerprint() + [state: w.tipStateJson()]
                },
                invariant: { TakeKillPointWorld w ->
                    assert pickup.consults == 0 && pickup.gnomeRounds == 0: 'the pickup consulted or ran a round'
                    def report = (pickup.outcome as TaskOutcome.Escalated).report() as EscalationReport.DecisionNeeded
                    assert report.question() == REQUEST.question()
                    assert (report.consults()*.outcome() as List<RecordedConsult.CannotDecide>)*.reason()*.forLog() == [REASON]:
                    'the report lost the arbiter\'s reason'
                    assert w.tipState().consultsUsed() == 1: 'the count moved'
                },
                frozenShapes: ['InProgress'],
                converged: 'Parked')
    }

    /** One stage with an arbiter of budget three; {@code manual}, so its pass stops at the gate. */
    static PipelineDefinition pipeline() {
        def decisions = new DecisionsSection(new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'opus', [:]), 'rules.md', 3, DecisionScope.TASK)
        new PipelineDefinition('1', new AutonomyLimits(1), [
            new StageDefinition(STAGE, 'purpose', [], [],
            new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model-x', [:]),
            'instructions.md', [], new AutonomyLimits(1), AdvancementMode.MANUAL, false, decisions)
        ])
    }

    static TakeKillPointWorld fresh(Closure worldFor, ArbiterResumePickup pickup) {
        pickup.reset()
        worldFor.call(pipeline()) as TakeKillPointWorld
    }

    private static void decidedStep(TakeKillPointWorld world, int index) {
        def asking = asked(world.taskId, new RecordedConsult.Decided(new ConsultOption.Gnome(UntrustedText.agent('keep it')), UntrustedText.agent('rule 1')))
        if (index == 1) {
            world.roundCommit(asking)
        } else if (index == 2) {
            def stop = asking.attempts().last().stop() as Stop.DecisionNeeded
            world.store.apply(world.taskId, new RunCommand.ArbiterDecided(DecisionBuilder.consulted(STAGE, stop).get(), RuleFreeLaw.DEFINITION))
        }
    }

    /** The asking round's commit as the live transition records it: consult on the stop, counted. */
    static TaskState asked(String taskId, RecordedConsult.Outcome outcome) {
        def stop = REQUEST.consulted(new RecordedConsult(author(), DecisionScope.TASK, AT, outcome, []))
        def round = AttemptRecords.identified(taskId, STAGE, AttemptRecords.TOKEN, 0,
                AttemptRecord.Result.DECISION_NEEDED, AT, [], ExecutorUsage.none(), [], REQUEST)
                .consulted(Participants.decision(author(), ExecutorUsage.none()), stop)
        StartStates.at(STAGE).recordConsultedRound(round, ExecutorVersions.none())
    }

    private static String author() {
        DescribedExecutors.none().executorOf(pipeline().stages().first().decisions()).name()
    }
}
