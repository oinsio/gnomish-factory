package com.github.oinsio.gnomish.app.killpoint

import com.github.oinsio.gnomish.app.KeptBoxKill
import com.github.oinsio.gnomish.app.ParkPipelines
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import java.time.Instant

/**
 * The resumed write as a kill-point table row (FR7, NFR-R1, NFR-R2 of make-checkpoint-gate-durable,
 * design D4, D8): an {@code AttemptsExhausted} park delivered, returned by a human without a reply
 * and claimed again; the resumed write is its one durable step — the outcome consumed and the
 * attempts reset, together, in one commit.
 *
 * <p>A kill right after it freezes the reset state — {@code Created}, since the reset emptied the
 * stage's round history — whose recovery owner is the stage engine, reached through the
 * ordinary take resume: the return grants exactly the one attempt the limit
 * allows, the round runs, fails its check again, and parks. Neither that pickup nor the second
 * consumes the outcome again — the tip's outcome is {@code null}, so no route reaches the resumed
 * write — and the attempts the round used stay used.
 *
 * <p>The host row's recovery runs a real round. The container row cannot, for the reason {@link
 * ReclaimKillPoints} gives: the container's round closes inside a box this daemon-free matrix
 * cannot start (a box over the scripted docker never lands its snapshot). So the container row
 * ({@link #keptBox}) stops where that limit starts: its recovery ends at the resume's preparation,
 * which settles the box the parked round left kept (D20 of model-task-run-aggregate), and runs no
 * round; the round the return grants is the host row's to show. The container's resumed write
 * itself — the one commit — is pinned on both media by {@code ConsumedOutcomeIdentitySpec}.
 */
final class ResumedKillPoints {

    private ResumedKillPoints() {}

    /**
     * @param medium the branch medium's name, as an assertion message shows it
     * @param worldFor {@code (PipelineDefinition) -> TakeKillPointWorld}: a fresh claimed task
     */
    static KillPointTransition transition(String medium, Closure worldFor) {
        def definition = ParkPipelines.escalating()
        new KillPointTransition(
                name: "${medium} resumed write of a returned escalation",
                steps: [
                    'the resumed commit'
                ],
                world: {
                    returnedEscalation(worldFor.call(definition) as TakeKillPointWorld)
                },
                step: { TakeKillPointWorld w, int index ->
                    w.store.apply(w.taskId, new RunCommand.ReturnWithoutReply())
                },
                shape: { TakeKillPointWorld w -> w.shape() },
                // The round re-parks the task, and a parked task is taken by nobody until its human
                // answers again — which this row does not play — so the second pickup is empty.
                pickup: { TakeKillPointWorld w ->
                    if (!w.parked()) {
                        w.pickup()
                    }
                },
                fingerprint: { TakeKillPointWorld w ->
                    w.fingerprint() + [state: w.tipStateJson()]
                },
                invariant: { TakeKillPointWorld w ->
                    assert w.subjects().count('gnomish: task resumed') == 1: 'the outcome was consumed more than once'
                    assert w.agentRounds.call() == 1: 'the return did not grant exactly one round'
                    assert w.tipState().attemptsUsed() == 1: 'the attempt the round used was reset again'
                },
                // Created, not InProgress: the reset empties the stage's round history, so the tip
                // classifies as a stage not yet run — the same owner, the stage engine (D8).
                frozenShapes: ['Created'],
                converged: 'Parked')
    }

    /**
     * The container row, with the parked round's box kept (D20 of model-task-run-aggregate): a round
     * of {@code build} closed with a denial in its record and parked exhausted; the resumed commit
     * lands while the box stands and empties the round list, and the pickup after the kill is the
     * settlement the continuation runs after the commit — the kept guard's other denial recorded
     * once, the closed round's not again, the box removed — and no round.
     *
     * @param worldFor {@code (PipelineDefinition) -> TakeKillPointWorld}: a fresh claimed container task
     */
    static KillPointTransition keptBox(Closure worldFor) {
        def definition = ParkPipelines.escalating()
        def row = new KillPointTransition(
                name: 'container resumed write of a returned escalation',
                steps: [
                    'the resumed commit'
                ],
                world: {
                    def w = worldFor.call(definition) as TakeKillPointWorld
                    KeptBoxKill.commitRound(w.repoDir, w.taskId, KeptBoxKill.closedRound())
                    parkedAndReturned(w)
                },
                step: { TakeKillPointWorld w, int index ->
                    w.store.apply(w.taskId, new RunCommand.ReturnWithoutReply())
                },
                shape: { TakeKillPointWorld w -> w.shape() },
                pickup: { TakeKillPointWorld w -> KeptBoxRows.settle(w) },
                fingerprint: { TakeKillPointWorld w ->
                    w.fingerprint() + [state: w.tipStateJson()]
                },
                invariant: { TakeKillPointWorld w ->
                    assert w.subjects().count('gnomish: task resumed') == 1: 'the outcome was consumed more than once'
                    assert w.agentRounds.call() == 0: 'the recovery ran a round past the preparation'
                    assert w.tipState().attempts().isEmpty(): 'the settlement rewrote the reset round list'
                },
                // The settlement writes service commits and task.json alone: the reset state stays.
                frozenShapes: ['Created'],
                converged: 'Created')
        KeptBoxRows.extend(row, true)
    }

    /** The premise: a round that failed its check, the exhausted park delivered and receipted, the return. */
    private static TakeKillPointWorld returnedEscalation(TakeKillPointWorld world) {
        world.roundCommit(StartStates.at('build').recordQualityFailure(AttemptRecords.of(0,
                AttemptRecord.Result.QUALITY_FAILURE, Instant.parse('2026-10-08T09:00:00Z'), [], ExecutorUsage.none(),
                [], Stop.none()), ExecutorVersions.none()))
        parkedAndReturned(world)
    }

    /** The exhausted park of the tip's round, delivered and receipted, then the human's return. */
    private static TakeKillPointWorld parkedAndReturned(TakeKillPointWorld world) {
        world.store.apply(world.taskId, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(world.tipState(), FinalContextFixture.ANY,
                new EscalationReport.AttemptsExhausted(1))), TrackerWrite.OWED))
        world.tracker.park(world.ref, ParkReason.ESCALATION, 'stopped for a human')
        world.store.confirmTerminalWrite(world.taskId)
        world.returnedAndReclaimed()
        world
    }
}
