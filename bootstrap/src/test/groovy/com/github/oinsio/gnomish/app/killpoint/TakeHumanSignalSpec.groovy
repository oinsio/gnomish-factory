package com.github.oinsio.gnomish.app.killpoint

import static com.github.oinsio.gnomish.app.HumanSignals.REPLY
import static com.github.oinsio.gnomish.app.HumanSignals.law
import static com.github.oinsio.gnomish.app.HumanSignals.line
import static com.github.oinsio.gnomish.app.HumanSignals.moved
import static com.github.oinsio.gnomish.app.HumanSignals.transitionLines

import com.github.oinsio.gnomish.app.BranchHistory
import com.github.oinsio.gnomish.app.RunKills
import com.github.oinsio.gnomish.app.TakeOrder
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * A tracker reply that opens with a signal line, resumed by a real {@code take} on both media over a
 * bare origin (FR10, design D7, D9 of add-signal-transitions): one decision commit moves the task, the
 * acknowledge follows it as for any reply, and the engine continues at the rule's target.
 */
class TakeHumanSignalSpec extends Specification implements TakeKillPointWorlds {

    @TempDir
    Path root

    /** A task whose question at implement was parked and answered in the tracker, claimed again. */
    private TakeKillPointWorld answered(String medium) {
        def world = medium == 'host' ? takeHostWorld(root.resolve('w'), law()) : takeContainerWorld(root.resolve('w'), law())
        def asked = new EscalationReport.DecisionNeeded(UntrustedText.agent('which?'), ConsultOptions.ofGnome([
            UntrustedText.agent('a')
        ]))
        world.store.apply(world.taskId, new RunCommand.End(new RecordedOutcome.Escalated(asked), TrackerWrite.OWED))
        world.tracker.park(world.ref, ParkReason.ESCALATION, 'which?')
        world.store.confirmTerminalWrite(world.taskId)
        world.trackerHarness.reply(world.ref, REPLY, Instant.parse('2026-12-27T00:00:00Z'))
        world
    }

    private static BranchHistory history(TakeKillPointWorld world) {
        new BranchHistory(world.repoDir.resolveSibling('origin.git'), world.taskId)
    }

    // Scenario: pipeline/stage-transitions / A reply with a signal line moves a parked task
    // Scenario: pipeline/stage-transitions / A transition taken is logged once
    def "FR10: on #medium, a tracker reply opening with a signal line is one decision commit that moves the task, acknowledged after it, and the take continues at the target"() {
        given:
        def world = answered(medium)
        def history = history(world)
        def parked = history.tip()

        when:
        def lines = transitionLines { world.pickUpAfterKill() }
        def decided = history.after(parked).first()

        then: 'the decision commit carries the reply, the cleared park and the transition'
        history.outcome(decided) == null
        history.decisionBodies(decided) == [REPLY]
        history.record(decided).context().decisions()[0].signal() == Optional.of(new Signal('plan-invalid'))
        moved(history.state(parked), history.state(decided))

        and: 'the reply is consumed, and the round after the commit is the target stage\'s'
        world.tracker.collectDecisions(world.ref).isEmpty()
        world.agentRounds.call() == 1
        history.decisionBodies(history.tip()) == [REPLY]
        history.position(history.tip()) == history.position(decided)

        and:
        lines == [
            line(world.taskId, history.state(decided).visit().number())
        ]

        where:
        medium << ['host', 'container']
    }

    // NFR-R1, FR12 of harden-task-branch-contract: the kill window between the decision commit and its acknowledge
    // Scenario: pipeline/stage-transitions / A recovered transition is not logged again
    def "NFR-R1: on #medium, a take killed after the decision commit is continued at the target by the next pickup, which acknowledges and records no second decision"() {
        given: 'an instance that claims the returned task, and whose process dies at the acknowledge'
        def world = answered(medium)
        def history = history(world)
        def parked = history.tip()
        world.trackerHarness.returnToReady(world.ref)
        def order = world.claimAsSecondInstance()

        when:
        boolean died = false
        def firstLines = transitionLines {
            try {
                world.secondRoutes.route.call(new TakeOrder(order.run(), order.trackerTask(), DyingTracker.beforeAcknowledge(world.tracker), order.instanceId()))
            } catch (RunKills.SimulatedKill ignored) {
                died = true
            }
        }

        then: 'the transition is on the branch, the reply still pending, and no round ran'
        died
        history.after(parked).size() == 1
        def killed = history.tip()
        moved(history.state(parked), history.state(killed))
        world.tracker.collectDecisions(world.ref)*.body() == [REPLY]
        world.agentRounds.call() == 0
        firstLines == [
            line(world.taskId, history.state(killed).visit().number())
        ]

        when: 'the dead claim is reaped, and the task is taken again'
        world.reap()
        def lines = transitionLines { world.takeAsSecondInstance() }

        then:
        world.tracker.collectDecisions(world.ref).isEmpty()
        world.agentRounds.call() == 1
        history.after(killed).every {
            history.decisionBodies(it) == [REPLY]
        }
        history.position(history.tip()) == history.position(killed)
        lines.isEmpty()

        where:
        medium << ['host', 'container']
    }
}
