package com.github.oinsio.gnomish.app.killpoint

import com.github.oinsio.gnomish.app.GateReplies
import com.github.oinsio.gnomish.app.GateSignals
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunChange
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TrackerWrite

/**
 * A stage's signal held at its gate until a human approves, as one kill-point row (FR11, NFR-R1, NFR-R2
 * of add-signal-transitions; design D7, D12): the round commit records the pending signal (row 15), the
 * park follows it, and the approval commit takes the transition (row 21). Before the park reached the
 * tracker the pickup owes the park alone, and the counts stay zero until the human returns the task.
 */
final class GateSignalKillPoints {

    private GateSignalKillPoints() {}

    static KillPointTransition pendingSignal(String medium, Closure worldFor) {
        new SignalRow(
                name: "${medium} stage's signal held at a gate, then approved (rows 15 and 21)",
                steps: [
                    'the round commit with the pending signal',
                    'the park outcome commit carrying the pending marker',
                    'the tracker park',
                    'the receipt clearing the pending marker',
                    'the approval commit',
                ],
                world: { worldFor.call(GateSignals.law()) },
                step: { TakeKillPointWorld w, int index -> step(w, index) },
                frozen: ['AwaitingApproval'] * 4 + ['InProgress'],
                converged: ['AwaitingApproval'] * 2 + ['InProgress'] * 3,
                target: 'revise',
                moved: GateSignals.&followed).transition()
    }

    static void step(TakeKillPointWorld world, int index) {
        switch (index) {
            case 0: world.roundCommit(GateSignals.passed()); break
            case 1: world.store.apply(world.taskId, new RunCommand.End(new RecordedOutcome.Paused('build'), TrackerWrite.OWED)); break
            case 2: world.tracker.park(world.ref, ParkReason.CHECKPOINT, 'stopped for a human'); break
            case 3: world.store.confirmTerminalWrite(world.taskId); break
            default:
                world.returnedAndReclaimed()
                assert world.store.apply(world.taskId, new RunCommand.Approve(new Position.AwaitingApproval('build'), world.definition)) instanceof RunChange.Applied
        }
    }

    /** A gate of {@code GateReplies.law()} with its pending signal, whose park reached the tracker. */
    static TakeKillPointWorld parked(Closure worldFor) {
        def world = worldFor.call(GateReplies.law()) as TakeKillPointWorld
        (0..3).each { step(world, it) }
        world
    }
}
