package com.github.oinsio.gnomish.app.killpoint

import static com.github.oinsio.gnomish.app.GateSignals.APPROVED
import static com.github.oinsio.gnomish.app.GateSignals.followed
import static com.github.oinsio.gnomish.app.GateSignals.heldAtGate
import static com.github.oinsio.gnomish.app.GateSignals.law
import static com.github.oinsio.gnomish.app.GateSignals.line
import static com.github.oinsio.gnomish.app.GateSignals.passed
import static com.github.oinsio.gnomish.app.HumanSignals.transitionLines

import com.github.oinsio.gnomish.app.BranchHistory
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunChange
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * A gate that holds a pending signal, picked up by a real {@code take} on both media over a bare origin
 * (FR11, design D7, D12 of add-signal-transitions). A human's return of the checkpoint is one approval
 * commit that moves the task to the rule's target. Each feature starts at a kill window: after the round
 * commit that holds the signal (row 15), and after the approval commit (row 21).
 */
class TakeGateSignalSpec extends Specification implements TakeKillPointWorlds {

    @TempDir
    Path root

    /** A task whose {@code manual} stage passed with its signal, killed right after the round commit. */
    private TakeKillPointWorld gated(String medium) {
        def world = medium == 'host' ? takeHostWorld(root.resolve('w'), law()) : takeContainerWorld(root.resolve('w'), law())
        world.roundCommit(passed())
        assert heldAtGate(world.tipState())
        world
    }

    // Scenario: pipeline/stage-transitions / Approval follows the pending signal
    // Scenario: pipeline/stage-transitions / A transition taken is logged once
    def "FR11, NFR-R1: on #medium, a signalled gate killed before its park is parked by the next take, and the human's return is one approval commit that moves the task by the rule"() {
        given:
        def world = gated(medium)
        def killed = world.tipState()

        when: 'another instance takes the task: the checkpoint is owed, nothing is approved'
        def parkLines = transitionLines {
            world.takeAsSecondInstance()
        }

        then:
        world.tipState() == killed
        world.tracker.fetchTask(world.ref).state().reason() == ParkReason.CHECKPOINT
        world.agentRounds.call() == 0
        !world.subjects().contains(APPROVED)
        parkLines.isEmpty()

        when: 'the human returns the checkpoint'
        def history = new BranchHistory(world.repoDir.resolveSibling('origin.git'), world.taskId)
        def parked = history.tip()
        world.trackerHarness.returnToReady(world.ref)
        def lines = transitionLines {
            world.takeAsSecondInstance()
        }
        def approval = history.after(parked).first()

        then: 'the approval commit carries the whole transition'
        history.subject(approval) == APPROVED
        history.outcome(approval) == null
        followed(killed, history.state(approval))

        and: 'one round of the target ran after it, under the one approval'
        world.agentRounds.call() == 1
        world.tipState().position() == new Position.AtStage('revise')
        world.subjects().count(APPROVED) == 1

        and:
        lines == [
            line(world.taskId, history.state(approval).visit().number())
        ]

        where:
        medium << ['host', 'container']
    }

    // Scenario: pipeline/stage-transitions / A recovered transition is not logged again
    def "NFR-R1: on #medium, a take killed after the approval commit is continued at the target by the next pickup, and no pickup approves or moves the task again"() {
        given: 'the checkpoint delivered and returned, and an instance that dies right after its approval commit'
        def world = gated(medium)
        world.store.apply(world.taskId, new RunCommand.End(new RecordedOutcome.Paused('build'), TrackerWrite.OWED))
        world.tracker.park(world.ref, ParkReason.CHECKPOINT, 'stopped for a human')
        world.store.confirmTerminalWrite(world.taskId)
        world.returnedAndReclaimed()
        def parked = world.tipState()
        assert world.store.apply(world.taskId, new RunCommand.Approve(new Position.AwaitingApproval('build'), law())) instanceof RunChange.Applied
        def killed = world.tipState()
        assert followed(parked, killed)

        when:
        def lines = transitionLines {
            world.takeAsSecondInstance()
        }

        then: 'the round of the target ran, on the counts the approval recorded'
        world.agentRounds.call() == 1
        world.tipState().position() == killed.position()
        world.tipState().transitions() == killed.transitions()
        world.subjects().count(APPROVED) == 1
        lines.isEmpty()

        when: 'the pickup after it'
        def second = transitionLines {
            world.takeAsSecondInstance()
        }

        then:
        world.tipState().transitions() == killed.transitions()
        world.subjects().count(APPROVED) == 1
        second.isEmpty()

        where:
        medium << ['host', 'container']
    }
}
