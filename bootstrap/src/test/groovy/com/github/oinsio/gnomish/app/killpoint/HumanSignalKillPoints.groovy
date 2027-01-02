package com.github.oinsio.gnomish.app.killpoint

import com.github.oinsio.gnomish.app.GateReplies
import com.github.oinsio.gnomish.app.HumanSignals
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.DecisionBuilder
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.HumanAuthor
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunChange
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant

/**
 * A human's signal as kill-point rows (FR10, NFR-R1, NFR-R2 of add-signal-transitions; design D7, D9,
 * D12): a tracker reply that opens with {@code Signal: <name>}, at an escalation (row 19) and at a gate
 * that holds another signal (row 22). The decision commit is the whole transition, and the acknowledge
 * of the reply follows it.
 */
final class HumanSignalKillPoints {

    private static final Instant AT = Instant.parse('2026-12-28T00:00:00Z')
    private static final EscalationReport ASKED = new EscalationReport.DecisionNeeded(UntrustedText.agent('which?'), ConsultOptions.ofGnome([
        UntrustedText.agent('a')
    ]))

    private HumanSignalKillPoints() {}

    /** Row 19. */
    static KillPointTransition atEscalation(String medium, Closure worldFor) {
        row("${medium} human's signal at an escalation (row 19)", HumanSignals.REPLY, ASKED, 'Answered', 'revise-plan', HumanSignals.&moved) {
            escalated(worldFor)
        }
    }

    /** A question of {@code implement} under {@code HumanSignals.law()}, whose park reached the tracker. */
    static TakeKillPointWorld escalated(Closure worldFor) {
        def world = worldFor.call(HumanSignals.law()) as TakeKillPointWorld
        world.store.apply(world.taskId, new RunCommand.End(new RecordedOutcome.Escalated(ASKED), TrackerWrite.OWED))
        world.tracker.park(world.ref, ParkReason.ESCALATION, 'which?')
        world.store.confirmTerminalWrite(world.taskId)
        world
    }

    /** Row 22. */
    static KillPointTransition atGate(String medium, Closure worldFor) {
        row("${medium} human's signal at a gate (row 22)", GateReplies.SEND_BACK, null, 'Answered', 'rethink', GateReplies.&sentBack) {
            GateSignalKillPoints.parked(worldFor)
        }
    }

    private static KillPointTransition row(String name, String reply, EscalationReport question, String shape, String target,
            Closure moved, Closure parked) {
        new SignalRow(
                name: name,
                steps: [
                    'the decision commit',
                    'the acknowledge of the reply',
                ],
                world: { returned(parked.call() as TakeKillPointWorld, reply) },
                step: { TakeKillPointWorld w, int index ->
                    if (index == 0) {
                        def answer = DecisionBuilder.answering(w.definition, w.tipState().position(), question, [], reply, HumanAuthor.TRACKER, AT)
                        assert w.store.apply(w.taskId, new RunCommand.ReturnWithReply(answer, w.definition)) instanceof RunChange.Applied
                    } else {
                        w.tracker.acknowledgeDecision(w.ref, reply)
                    }
                },
                frozen: [shape] * 2,
                converged: [shape] * 2,
                target: target,
                decisions: [reply],
                moved: moved).transition()
    }

    /** The human's reply and return, claimed again by the instance that dies in the row. */
    private static TakeKillPointWorld returned(TakeKillPointWorld world, String reply) {
        assert world.tracker.fetchTask(world.ref).state() instanceof TrackerTaskState.AwaitingHuman
        world.trackerHarness.reply(world.ref, reply, AT)
        world.returnedAndReclaimed()
        world
    }
}
