package com.github.oinsio.gnomish.app.killpoint

import static com.github.oinsio.gnomish.app.GateReplies.SEND_BACK
import static com.github.oinsio.gnomish.app.GateReplies.law
import static com.github.oinsio.gnomish.app.GateReplies.pendingRuleGone
import static com.github.oinsio.gnomish.app.GateReplies.sentBack
import static com.github.oinsio.gnomish.app.HumanSignals.transitionLines

import com.github.oinsio.gnomish.app.GateSignals
import com.github.oinsio.gnomish.app.RunKills
import com.github.oinsio.gnomish.app.TakeOrder
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.MismatchCause
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * The kill windows of a gate the law cannot open any more, on both media over a bare origin (design D25
 * of add-signal-transitions): the acknowledge of a reply that was recorded over a mismatch park, and the
 * mismatch park whose tracker write is owed. The replies themselves are {@code TakeGoneGateReplySpec}'s.
 *
 * <p>Implements FR11, FR15, NFR-R1 of add-signal-transitions (task 7.5a).
 */
class TakeGoneGateReplyKillSpec extends Specification implements GateReturns {

    private static final List<String> MEDIA = ['host', 'container']

    @TempDir
    Path root

    // NFR-R1: the windows of the return of a checkpoint hold for the return of a mismatch
    // Scenario: tracker/github-tracker / Kill between branch append and acknowledge
    def "NFR-R1: on #medium, a take that dies after it recorded the reply to a mismatch and before the acknowledge is continued by the next pickup, which records no second decision"() {
        given:
        goneGate(root, medium, true)
        world.trackerHarness.reply(world.ref, SEND_BACK, Instant.parse('2026-12-28T00:00:00Z'))
        world.trackerHarness.returnToReady(world.ref)
        def order = world.claimAsSecondInstance()

        when:
        world.secondRoutes.route.call(new TakeOrder(order.run(), order.trackerTask(), DyingTracker.beforeAcknowledge(world.tracker), order.instanceId()))

        then: 'the decision is on the branch, and the reply still pending'
        thrown(RunKills.SimulatedKill)
        history.after(parked).size() == 1
        def killed = history.tip()
        sentBack(history.state(parked), history.state(killed))
        pendingReplies() == [SEND_BACK]
        world.agentRounds.call() == 0

        when: 'the dead claim is reaped, and the task is taken again'
        world.reap()
        def lines = transitionLines { world.takeAsSecondInstance() }

        then:
        pendingReplies().isEmpty()
        world.agentRounds.call() == 1
        history.after(killed).every {
            history.decisionBodies(it) == [SEND_BACK]
        }
        lines.isEmpty()

        where:
        medium << MEDIA
    }

    // A park the branch owes the tracker is settled first; no human has read it, so no reply answers it yet
    def "on #medium, a mismatch park of a gate that never reached the tracker is delivered with its signals, and a reply to an earlier park stays unread"() {
        given: 'an earlier park the human answered, before the instance that ran the stage claimed the task'
        freshWorld(root, medium)
        world.tracker.park(world.ref, ParkReason.INFRA, 'the base could not be refreshed')
        world.trackerHarness.reply(world.ref, SEND_BACK, Instant.parse('2026-12-28T00:00:00Z'))
        world.trackerHarness.returnToReady(world.ref)
        world.tracker.claim(world.ref, world.instanceId.value())

        and: 'the park commit of the gate landed, and its tracker write is owed'
        world.roundCommit(GateSignals.passed())
        world.secondUnderLaw.call(pendingRuleGone())
        world.store.apply(world.taskId, new RunCommand.End(new RecordedOutcome.Escalated(
                        new EscalationReport.PipelineMismatch(new MismatchCause.RuleGone(GateSignals.PENDING_RULE))), TrackerWrite.OWED))

        when:
        world.takeAsSecondInstance()

        then:
        parkReason() == ParkReason.INFRA
        parkReports().last().contains('A reply may name one of these signals on its first line:\nSignal: plan-invalid')
        history.decisionBodies(history.tip()) == []
        pendingReplies() == [SEND_BACK]
        world.agentRounds.call() == 0

        where:
        medium << MEDIA
    }
}
