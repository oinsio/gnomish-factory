package com.github.oinsio.gnomish.app.killpoint

import com.github.oinsio.gnomish.adapter.git.LocalBoxEnvironment
import com.github.oinsio.gnomish.adapter.tracker.inmemory.CorrespondenceEntry
import com.github.oinsio.gnomish.app.KillPointTakeRoutes
import com.github.oinsio.gnomish.app.RunKills
import com.github.oinsio.gnomish.app.TakeOrder
import com.github.oinsio.gnomish.app.TaskGitFixture
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.app.port.git.ParkDeliveryVerdict
import com.github.oinsio.gnomish.app.port.git.RecordedRoundsRead
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.take.AbortFuse
import com.github.oinsio.gnomish.app.take.AbortHandler
import com.github.oinsio.gnomish.app.take.FinishTransition
import com.github.oinsio.gnomish.app.take.ParkTransition
import com.github.oinsio.gnomish.app.take.TerminalTransitions
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeRetries
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.gitobjects.GitObjects
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * Identity spec of design D8's row "Recorded rounds of a task" and D5 as amended 2026-12-05 of
 * harden-verification-integrity ({@code testing.md}, "Invariant specs across a flow"): the finish
 * report lists the rounds the branch records, read through the one usage walk up to the register —
 * so a fresh finish, which reads before the exit's outcome commit, and a finish recovered after a
 * kill behind that commit, which reads past it, post the same text, with the rounds of every stage.
 * Component specs show the read and the render; only the flow on a real clone and a bare origin
 * shows the two exits read the same rows.
 *
 * <p>Both media, with their production round writers ({@link TakeKillPointWorlds}): on the host the
 * fresh run is the real take routes driving the engine with the fake agent, and its kill is the
 * tracker write dying after the outcome commit; in the container the rounds are the production
 * container round ({@link ContainerRoundWriter}, daemon-free over a local box), the outcome commit
 * the container's own lifecycle store, and the fresh finish the slot's outcome dispatch. The
 * recovered finish is, on both, the next {@code take} as production sequences it.
 *
 * <p>FR24, UX2 of harden-verification-integrity.
 */
class TrackerReportRecordIdentitySpec extends Specification implements TakeKillPointWorlds {

    @TempDir
    Path tempDir

    /** Two automatic stages, so the completed state holds no round and the history holds both stages'. */
    private static final PipelineDefinition TWO_STAGES = new PipelineDefinition('1', new AutonomyLimits(1), [
        stage('build'),
        stage('review')
    ])

    private static StageDefinition stage(String name) {
        new StageDefinition(name, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model-x', [:]),
        'instructions.md', [], new AutonomyLimits(1), AdvancementMode.AUTO)
    }

    /** Both runs stand at one instant, so the durations their reports list do not follow the machine's load. */
    @Override
    KillPointTakeRoutes takeRoutes() {
        new KillPointTakeRoutes({
            VirtualTimeEquipment.standing(Instant.EPOCH)
        })
    }

    /** The tracker of one take that dies at the finish write, after the outcome commit: the kill. */
    static final class KilledAtFinish implements Tracker {
        @Delegate
        final Tracker inner

        KilledAtFinish(Tracker inner) {
            this.inner = inner
        }

        @Override
        void finish(TaskRef ref, String summary) {
            throw new RunKills.SimulatedKill('before the tracker finish')
        }
    }

    // Scenario: tracker/tracker-take / A recovered finish posts the same report
    // Scenario: tracker/tracker-take / The finish report lists every stage's rounds
    def "FR24: on #medium a fresh finish and one recovered after a kill behind the outcome commit post the same report"() {
        when: 'one task finishes as it runs, and another is killed behind its outcome commit and picked up'
        def fresh = finished(medium, tempDir.resolve('fresh'), false)
        def recovered = finished(medium, tempDir.resolve('recovered'), true)

        then: 'the two reports are the same text'
        recovered == fresh

        and: 'it lists the rounds of every stage, from the record: the completed state holds none'
        def lines = fresh.readLines()
        lines.indexOf('  Stage build:') > lines.indexOf('Rounds:')
        lines.indexOf('  Stage review:') > lines.indexOf('  Stage build:')
        lines.count { it.startsWith('    Round 0: passed') } == 2
        !fresh.contains('Rounds: unavailable')

        where:
        medium << ['host', 'container']
    }

    /** The finish report one task's tracker received, after a fresh finish or a kill and its pickup. */
    private String finished(String medium, Path root, boolean killed) {
        Files.createDirectories(root)
        def world = medium == 'host' ? takeHostWorld(root, TWO_STAGES) : takeContainerWorld(root, TWO_STAGES)
        if (medium == 'host') {
            hostRun(world, killed)
        } else {
            containerRun(world, root, killed)
        }
        if (killed) {
            assert world.shape() == 'CompletedUncleaned': "the kill froze ${world.shape()}"
            world.takeAsSecondInstance()
        }
        def finishes = world.trackerHarness.thread(world.ref).findAll {
            it.kind() == CorrespondenceEntry.Kind.FINISH
        }
        assert finishes.size() == 1
        finishes.first().text()
    }

    /** Host: the take routes run the pipeline and finish it, through a tracker that dies there when {@code killed}. */
    private static void hostRun(TakeKillPointWorld world, boolean killed) {
        TakeOrder order = world.takeOrder()
        if (!killed) {
            world.routes.route.call(order)
            return
        }
        def dying = new TakeOrder(order.run(), order.trackerTask(), new KilledAtFinish(world.tracker), order.instanceId())
        try {
            world.routes.route.call(dying)
            assert false: 'the take was not killed at its finish'
        } catch (RunKills.SimulatedKill ignored) {
            // The process died after the outcome commit, before the tracker write.
        }
    }

    /**
     * Container: the production round of every stage, then the completion's outcome commit as
     * {@code ContainerRunTermination.completeAndDispose} records it; the fresh finish is the slot's
     * outcome dispatch, and the kill is the process dying before it.
     */
    private static void containerRun(TakeKillPointWorld world, Path root, boolean killed) {
        def objects = GitObjects.open(world.repoDir.resolve('.git'), Files.createDirectories(root.resolve('index-run')))
        def writer = new ContainerRoundWriter(world, root, objects,
                VirtualTimeEquipment.standing(LocalBoxEnvironment.EXEC_STAMP.plusSeconds(3600)))
        def completed = writer.run() as TaskOutcome.Completed
        world.store.apply(world.taskId, new RunCommand.End(RecordedOutcome.of(completed), TrackerWrite.OWED))
        if (killed) {
            return
        }
        def dispatch = new com.github.oinsio.gnomish.app.TakeOutcomeDispatch(VirtualTimeRetries.terminalWrite(),
                new AbortFuse(new AbortHandler(world.tracker, new VirtualClock()), 3),
                new RecordedRoundsRead(TaskGitFixture.real().store()))
        def transitions = new TerminalTransitions(
                new ParkTransition.Fresh({
                    new ParkDeliveryVerdict.Delivered()
                }, {}),
                new FinishTransition.Fresh({}, {
                    world.store.finishCleanup(world.taskId)
                }))
        dispatch.dispatch(completed, TaskIdSanitizer.branchName(world.taskId), world.takeOrder(),
                transitions)
    }
}
