package com.github.oinsio.gnomish.app.killpoint

import com.github.oinsio.gnomish.adapter.git.state.EscalationReportDto
import com.github.oinsio.gnomish.adapter.git.state.TaskOutcomeDto
import com.github.oinsio.gnomish.adapter.tracker.inmemory.CorrespondenceEntry
import com.github.oinsio.gnomish.app.ParkPipelines
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.PendingSignal
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * The next {@code take} of a task whose recorded signal lost its rule (FR15 of
 * add-signal-transitions), on both media over a bare origin: the task parks as a pipeline mismatch
 * naming the stage and the signal, no approval commit is written, no agent round runs, and the
 * pickup after the park changes nothing. The task was recorded under a law whose stage {@code build}
 * leads back to itself on the signal; the factory that picks it up reads a law without that rule.
 */
class GoneRuleParkSpec extends Specification implements TakeKillPointWorlds {

    static final Signal SIGNAL = new Signal('needs-revision')
    static final String APPROVED = 'gnomish: task approved'

    @TempDir
    Path root

    // Scenario: pipeline/stage-transitions / A pending signal with no rule parks at approval
    def "FR15: on #medium, the approval of a gate whose pending signal lost its rule (#how) writes nothing, and the task parks as a mismatch"() {
        given:
        def world = recorded(medium, ruled())
        world.secondUnderLaw.call(ParkPipelines.lastGate())
        if (how == 'its checkpoint returned') {
            world.store.apply(world.taskId, new RunCommand.End(new RecordedOutcome.Paused('build'), TrackerWrite.OWED))
            world.tracker.park(world.ref, ParkReason.CHECKPOINT, 'stopped for a human')
            world.store.confirmTerminalWrite(world.taskId)
        }
        def recorded = world.tipState()
        assert recorded.pendingSignal() == Optional.of(new PendingSignal(SIGNAL, SignalSource.STAGE, []))

        when: 'the human returns the checkpoint, when one was delivered, and another instance takes the task'
        world.pickUpAfterKill()

        then: 'the gate holds as it was recorded, and no commit approved it'
        world.tipState() == recorded
        !world.subjects().contains(APPROVED)
        world.agentRounds.call() == 0

        and: 'the branch and the tracker carry the mismatch, naming the stage and the signal'
        parkedAsMismatch(world)

        when: 'a second pickup finds the parked task'
        def before = durable(world)
        world.pickUpAfterKill()

        then:
        durable(world) == before

        where:
        [medium, how] << [
            ['host', 'container'],
            [
                'its checkpoint returned',
                'its park lost'
            ]
        ].combinations()
    }

    // The ways out: under the same law the mismatch is raised again; once the rule is back the gate
    //     asks for its approval once more, because no approval was recorded.
    def "FR15: on #medium, a returned mismatch at a gate parks again under the same law, and asks for the approval again once the rule is back"() {
        given:
        def world = recorded(medium, ruled())
        world.secondUnderLaw.call(ParkPipelines.lastGate())
        world.takeAsSecondInstance()

        when: 'the human returns the task, the law unchanged'
        returnedAndTaken(world)

        then:
        parkedAsMismatch(world)
        parks(world).size() == 2

        when: 'the rule is back in the law'
        world.secondUnderLaw.call(ruled())
        returnedAndTaken(world)

        then:
        world.tipTask().outcome() instanceof TaskOutcomeDto.Paused
        world.tracker.fetchTask(world.ref).state().reason() == ParkReason.CHECKPOINT
        !world.subjects().contains(APPROVED)

        when: 'the human approves the checkpoint'
        returnedAndTaken(world)

        then: 'the approval follows the rule'
        world.subjects().count(APPROVED) == 1
        world.agentRounds.call() == 1
        world.tipState().transitions().lifetime() == 1

        where:
        medium << ['host', 'container']
    }

    // Scenario: pipeline/stage-transitions / A visit opened by a signal whose rule is gone parks at the stage
    def "FR15: on #medium, a visit whose signal lost its rule parks as a mismatch before any round, and the return runs the stage"() {
        given: 'the visit the signal opened, killed before its first round'
        def world = recorded(medium, ruled(AdvancementMode.AUTO))
        world.secondUnderLaw.call(ParkPipelines.asking())
        def recorded = world.tipState()
        assert recorded.visit().opening() == VisitOpening.SIGNALLED

        when:
        world.takeAsSecondInstance()

        then:
        parkedAsMismatch(world)
        world.tipState() == recorded
        world.agentRounds.call() == 0

        when: 'a second pickup finds the parked task'
        def before = durable(world)
        world.takeAsSecondInstance()

        then:
        durable(world) == before

        when: 'the human returns the task, the law unchanged'
        returnedAndTaken(world)

        then:
        world.agentRounds.call() == 1

        where:
        medium << ['host', 'container']
    }

    /** The world whose first round passed under {@code law} with its signal, killed after the round commit. */
    private TakeKillPointWorld recorded(String medium, PipelineDefinition law) {
        def world = medium == 'host' ? takeHostWorld(root.resolve('w'), law) : takeContainerWorld(root.resolve('w'), law)
        world.roundCommit(passed(law))
        world
    }

    private static void returnedAndTaken(TakeKillPointWorld world) {
        world.trackerHarness.returnToReady(world.ref)
        world.takeAsSecondInstance()
    }

    private void parkedAsMismatch(TakeKillPointWorld world) {
        def task = world.tipTask()
        assert task.outcome() instanceof TaskOutcomeDto.Escalated
        assert (task.lastEscalation() as EscalationReportDto.PipelineMismatch).goneRule() == new EscalationReportDto.Rule('build', 'needs-revision')
        assert task.trackerWritePending() != Boolean.TRUE
        assert world.tracker.fetchTask(world.ref).state().reason() == ParkReason.INFRA
        def report = parks(world).last().text()
        assert report.contains('build')
        assert report.contains('needs-revision')
        String branch = "gnomish/${world.taskId}"
        assert gitOutput(world.repoDir.resolveSibling('origin.git'), 'rev-parse', branch) == gitOutput(world.repoDir, 'rev-parse', branch)
    }

    private static List<CorrespondenceEntry> parks(TakeKillPointWorld world) {
        world.trackerHarness.thread(world.ref).findAll {
            it.kind() == CorrespondenceEntry.Kind.PARK
        }
    }

    private static Map durable(TakeKillPointWorld world) {
        world.fingerprint() + [state: world.tipStateJson(), subjects: world.subjects(), parks: parks(world).size(), rounds: world.agentRounds.call()]
    }

    /**
     * The state the stage's pass with the signal leaves under {@code law}: held at the gate of a
     * {@code manual} stage (row 15), followed into the next visit of an {@code auto} one (row 13).
     */
    private static TaskState passed(PipelineDefinition law) {
        def round = AttemptRecords.signalling(AttemptRecords.of(0, AttemptRecord.Result.PASSED, Instant.parse('2026-10-08T09:00:00Z'), [],
        ExecutorUsage.none(), [], Stop.none()), SIGNAL)
        StartStates.at('build').recordPassAndAdvance(round, law.findStage('build'), law, ExecutorVersions.none())
    }

    /** The law the task was recorded under: the one stage, whose signal leads back to itself. */
    private static PipelineDefinition ruled(AdvancementMode mode = AdvancementMode.MANUAL) {
        def plain = ParkPipelines.lastGate()
        def build = plain.findStage('build')
        new PipelineDefinition('1', build.limits(), [
            new StageDefinition(build.name(), build.purpose(), [], [], build.executor(), build.instructionsRef(), [], build.limits(), mode,
            false, null, [
                new TransitionRule(SIGNAL, 'build', [SignalSource.STAGE] as Set, OptionalInt.empty(), Optional.empty())
            ], Optional.empty())
        ])
    }
}
