package com.github.oinsio.gnomish.app.killpoint

import com.github.oinsio.gnomish.app.TaskGitFixture
import com.github.oinsio.gnomish.app.take.RecordedStateRead
import com.github.oinsio.gnomish.domain.engine.fake.RoundStates
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.gitobjects.GitObjects
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * The premise of design D14 of fix-untruthful-operator-reports, shown on both media with their
 * production round writers ({@link TakeKillPointWorlds}): the register's ref store is the factory
 * clone's on the host and in the container alike, so {@link RecordedStateRead} reads the state a
 * recorded round left by the clone's path alone. On the host the round lands in the task's
 * worktree; in the container it is the whole production round in a box, written through the clone's
 * objects, and the host keeps no worktree of the task at all.
 *
 * <p>FR16 of fix-untruthful-operator-reports.
 */
class RecordedStateReadMediaSpec extends Specification implements TakeKillPointWorlds {

    @TempDir
    Path tempDir

    private static final PipelineDefinition ONE_STAGE = new PipelineDefinition('1', new AutonomyLimits(1), [
        new StageDefinition('build', 'purpose', [], [], new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model-x', [:]),
        'instructions.md', [], new AutonomyLimits(1), AdvancementMode.AUTO)
    ])

    // FR16, D14: the recorded state is read in the factory clone on either medium
    def "FR16: on #medium the state a recorded round left is read by the clone's path"() {
        given:
        def root = Files.createDirectories(tempDir.resolve(medium))
        def world = medium == 'host' ? takeHostWorld(root, ONE_STAGE) : takeContainerWorld(root, ONE_STAGE)

        when: 'one production round of the medium is recorded'
        if (medium == 'host') {
            world.roundWriter.call(RoundStates.recorded(world.taskId, 'build', 0))
        } else {
            def objects = GitObjects.open(world.repoDir.resolve('.git'), Files.createDirectories(root.resolve('index-run')))
            new ContainerRoundWriter(world, root, objects).run()
        }
        def state = new RecordedStateRead(TaskGitFixture.real().store()).read(world.repoDir, world.taskId)

        then: 'the read names the state the branch records, with its round'
        state != null
        state.attempts().size() >= 1
        state.position() == world.tipState().position()
        state.attempts() == world.tipState().attempts()

        and: 'in the container no worktree of the task exists: only the clone could have answered'
        medium == 'host' || !gitOutput(world.repoDir, 'worktree', 'list', '--porcelain').contains(world.taskId)

        where:
        medium << ['host', 'container']
    }
}
