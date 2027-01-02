package com.github.oinsio.gnomish.app.killpoint

import static com.github.oinsio.gnomish.app.GateReplies.GO_ON

import com.github.oinsio.gnomish.app.BranchHistory
import com.github.oinsio.gnomish.app.GateReplies
import com.github.oinsio.gnomish.app.GateSignals
import com.github.oinsio.gnomish.app.ParkPipelines
import com.github.oinsio.gnomish.app.RunKills
import com.github.oinsio.gnomish.app.TakeOrder
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.Replies
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * The kill windows of a checkpoint returned with a reply, on both media over a bare origin (NFR-R1 of
 * add-signal-transitions; FR12 of harden-task-branch-contract): the durable steps are the approval
 * commit that records the reply, the acknowledge, and the next stage's round. The pickup after either
 * window records no second decision, posts the acknowledge when it is owed, and continues. The gate
 * whose park was never recorded is parked first, reply or none.
 *
 * <p>Implements FR10, FR11, NFR-R1 of add-signal-transitions (task 7.5).
 */
class TakeGateReplyKillSpec extends Specification implements TakeKillPointWorlds {

    private static final List<String> MEDIA = ['host', 'container']

    @TempDir
    Path root

    TakeKillPointWorld world
    BranchHistory history

    private void worldOf(String medium, PipelineDefinition definition) {
        world = medium == 'host' ? takeHostWorld(root.resolve('w'), definition) : takeContainerWorld(root.resolve('w'), definition)
        history = new BranchHistory(world.repoDir.resolveSibling('origin.git'), world.taskId)
    }

    private void delivered(TaskState gated) {
        world.roundCommit(gated)
        world.store.apply(world.taskId, new RunCommand.End(new RecordedOutcome.Paused('build'), TrackerWrite.OWED))
        world.tracker.park(world.ref, ParkReason.CHECKPOINT, 'stopped for a human')
        world.store.confirmTerminalWrite(world.taskId)
    }

    /** The human's reply and return, taken by an instance that dies where {@code dying} says. */
    private boolean diesAt(Closure dying) {
        world.trackerHarness.reply(world.ref, GO_ON, Instant.parse('2026-12-28T00:00:00Z'))
        world.trackerHarness.returnToReady(world.ref)
        def order = world.claimAsSecondInstance()
        try {
            world.secondRoutes.route.call(new TakeOrder(order.run(), order.trackerTask(), dying.call(world.tracker), order.instanceId()))
            return false
        } catch (RunKills.SimulatedKill ignored) {
            return true
        }
    }

    // Scenario: tracker/github-tracker / Kill between branch append and acknowledge
    // Scenario: tracker/tracker-take / Ack precedes acting
    def "NFR-R1: on #medium, a take killed #window is continued by the next pickup, which records no second decision and leaves nothing to acknowledge"() {
        given:
        worldOf(medium, GateReplies.law())
        delivered(TakeGateReplySpec.plainPass())
        def parked = history.tip()

        when:
        def died = diesAt(dying)

        then: 'the approval is on the branch, and no round ran'
        died
        history.after(parked).size() == 1
        def killed = history.tip()
        GateReplies.approved(history.state(parked), history.state(killed))
        world.tracker.collectDecisions(world.ref)*.body() == pending
        world.agentRounds.call() == 0

        when: 'the dead claim is reaped, and the task is taken again'
        world.reap()
        world.takeAsSecondInstance()

        then:
        world.tracker.collectDecisions(world.ref).isEmpty()
        world.agentRounds.call() == 1
        history.after(killed).every { history.decisionBodies(it) == [GO_ON] }
        (history.position(history.after(killed).last()) as Position).toString().contains('deploy')

        where:
        [
            medium,
            window,
            dying,
            pending
        ] << [
            MEDIA,
            [
                [
                    'after the approval commit, before the acknowledge',
                    DyingTracker.&beforeAcknowledge,
                    [GO_ON]
                ],
                [
                    'after the acknowledge, before the stage',
                    DyingTracker.&afterAcknowledge,
                    []
                ]
            ]
        ].combinations().collect { [it[0]] + it[1] }
    }

    // The gate of the last stage: its approval leads to the pipeline's end, where no round is left to run
    def "NFR-R1: on #medium, the acknowledge of a reply that approved the last gate is posted by the pickup that finishes the task"() {
        given:
        def last = ParkPipelines.lastGate('build')
        worldOf(medium, last)
        delivered(TaskState.atStart(last).recordPassAndAdvance(TakeGateReplySpec.plainPass().attempts().last(), last.findStage('build'), last,
                com.github.oinsio.gnomish.domain.engine.ExecutorVersions.none()))

        when:
        def died = diesAt(DyingTracker.&beforeAcknowledge)

        then:
        died
        history.position(history.tip()) == new Position.PipelineEnd()
        history.decisionBodies(history.tip()) == [GO_ON]

        when:
        world.reap()
        world.takeAsSecondInstance()

        then:
        world.tracker.fetchTask(world.ref).state() instanceof TrackerTaskState.Finished
        world.tracker.collectDecisions(world.ref).isEmpty()
        world.agentRounds.call() == 0

        where:
        medium << MEDIA
    }

    def "row 15: on #medium, a gate killed before its park is parked by the next take, which leaves a reply unread until the human returns the checkpoint"() {
        given:
        worldOf(medium, GateReplies.law())

        and: 'an earlier park the human answered, before the instance that ran the stage claimed the task'
        world.tracker.park(world.ref, ParkReason.INFRA, 'the base could not be refreshed')
        world.trackerHarness.reply(world.ref, GO_ON, Instant.parse('2026-12-28T00:00:00Z'))
        world.trackerHarness.returnToReady(world.ref)
        world.tracker.claim(world.ref, world.instanceId.value())
        world.roundCommit(GateSignals.passed())

        when:
        world.takeAsSecondInstance()

        then:
        (world.tracker.fetchTask(world.ref).state() as TrackerTaskState.AwaitingHuman).reason() == ParkReason.CHECKPOINT
        history.decisionBodies(history.tip()) == []
        world.tracker.collectDecisions(world.ref)*.body() == [GO_ON]
        world.agentRounds.call() == 0

        where:
        medium << MEDIA
    }

    // Scenario: pipeline/stage-transitions / A reply at a gate may overrule a decision
    def "FR10: on #medium, a reply at a gate that opens with Supersedes: #1 is recorded over record 1 and approves the gate"() {
        given: 'a task whose question was answered before its gate'
        worldOf(medium, GateReplies.law())
        world.store.apply(world.taskId, new RunCommand.End(new RecordedOutcome.Escalated(new EscalationReport.DecisionNeeded(
                        UntrustedText.agent('which?'), ConsultOptions.ofGnome([
                            UntrustedText.agent('a')
                        ]))), TrackerWrite.NONE))
        world.store.apply(world.taskId, Replies.returned(
                        new Decision('use MySQL', 'build', 'tracker', Instant.parse('2026-12-27T00:00:00Z'), DecisionScope.TASK), GateReplies.law()))
        delivered(world.tipState().recordPassAndAdvance(TakeGateReplySpec.plainPass().attempts().last(), GateReplies.law().findStage('build'), GateReplies.law(),
                com.github.oinsio.gnomish.domain.engine.ExecutorVersions.none()))
        def parked = history.tip()

        when:
        world.trackerHarness.reply(world.ref, 'Supersedes: #1\nuse PostgreSQL', Instant.parse('2026-12-28T00:00:00Z'))
        world.trackerHarness.returnToReady(world.ref)
        world.takeAsSecondInstance()
        def approval = history.after(parked).first()

        then:
        history.record(approval).context().decisions()*.supersedes() == [null, 1]
        history.position(approval) == new Position.AtStage('deploy')

        where:
        medium << MEDIA
    }
}
