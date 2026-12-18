package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.ServiceCommitMessages
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * Identity spec of the single-owner row "{@code Advancement}, next position" (design D5, D12 of
 * model-task-run-aggregate; {@code testing.md}, "Invariant specs across a flow"): the pass
 * transition asks {@code Advancement} for the position and the round commit records it; the engine
 * then continues from that recorded position, choosing none of its own. The component specs prove
 * each half; only a run over a bare origin proves they are joined — that the stage the engine ran
 * second is the stage the pass commit named, and that the last pass's commit, at the pipeline end,
 * is what the run completed from.
 *
 * <p>A real {@code gnomish run} ({@link GitModeRunner}) of a two-stage {@code auto} pipeline with
 * the fake agent, over a registered clone with a bare origin, as {@link HostContinuationMedium}
 * assembles it; every commit is read off origin through the production wire readers ({@link
 * BranchHistory}).
 *
 * <p>FR5, FR6 of model-task-run-aggregate.
 */
class RecordedPositionIdentitySpec extends Specification implements BareGitRepoFixture, AppAssemblyFixture {

    private static final String TASK = 'POS-1'

    @TempDir
    Path tempDir

    Path cloneDir
    Path origin
    RegisteredClone registeredClone

    def setup() {
        cloneDir = initWorkingRepo(tempDir, 'my-project')
        Files.createDirectories(cloneDir.resolve('.gnomish'))
        Files.writeString(cloneDir.resolve('.gnomish/instructions.md'), 'build it\n')
        commitAll(cloneDir)
        origin = initBareRepo(tempDir, 'origin.git')
        addRemote(cloneDir, 'origin', origin.toString())
        gitOutput(cloneDir, 'push', 'origin', 'HEAD:refs/heads/main')
        registeredClone = RegisteredCloneFixture.registered(tempDir.resolve('home'), cloneDir)
    }

    // FR5, FR6, D5: the engine continues from the position the pass commit recorded
    // Scenario: pipeline/stage-engine / The stage run next is the stage the pass commit names
    def "FR5: the stage the engine runs second is the stage the first stage's pass commit names"() {
        when: 'a two-stage auto pipeline runs to completion'
        def rounds = roundCommits(runToCompletion(twoStages()))

        then: 'the first stage passed in one round, and its commit names a stage of the pipeline'
        rounds.size() == 2
        def pass = rounds[0]
        pass.round.stage() == 'build'
        pass.round.result() == AttemptRecord.Result.PASSED
        pass.state.position() instanceof Position.AtStage

        and: 'the stage the engine ran next is the one that commit names'
        rounds[1].round.stage() == (pass.state.position() as Position.AtStage).name()
        rounds[1].round.stage() == 'deploy'
    }

    // FR5, FR6, D5: the last pass's commit records the pipeline end and the run completes from it
    // Scenario: pipeline/stage-engine / A pass on the last stage completes from the recorded position
    def "FR5: the last auto stage's pass commit records the pipeline end and the run completes"() {
        when: 'a two-stage auto pipeline runs'
        def history = runToCompletion(twoStages())
        def rounds = roundCommits(history)

        then: 'the run completed: no park, and the last round commit is the pass of the last stage at the pipeline end'
        def last = rounds.last()
        last.round.stage() == 'deploy'
        last.round.result() == AttemptRecord.Result.PASSED
        last.state.position() == new Position.PipelineEnd()

        and: 'no commit after it moves the position or records another round'
        history.after(last.commit).every {
            history.state(it) == null || history.position(it) == new Position.PipelineEnd()
        }
    }

    /** Runs {@link #TASK} through {@code definition} with the fake agent; a park fails the spec. */
    private BranchHistory runToCompletion(PipelineDefinition definition) {
        new GitModeRunner(newAssembly(new ByteArrayInputStream(new byte[0]),
                new PrintStream(new ByteArrayOutputStream(), true, 'UTF-8'),
                FakeAgentSupport.propertiesFor('plain-round')),
                TaskGitFixture.real(), registeredClone, LiveConsoleIO.onStdout())
                .run(new RunOrder(cloneDir, null, definition, false), context(TASK), TaskState.atStart(definition))
        new BranchHistory(origin, TASK)
    }

    /** The round commits of the branch on origin, oldest first, each with its state and the round it records. */
    private static List<Map> roundCommits(BranchHistory history) {
        history.commits().collect { String commit ->
            def state = history.state(commit)
            def round = state?.attempts() ? state.attempts().last() : null
            round != null && history.subject(commit) == ServiceCommitMessages.round(round)
                    ? [commit: commit, state: state, round: round]
                    : null
        }.findAll { it != null }
    }

    /** Two {@code auto} stages with no checks: each passes on its first round. */
    private static PipelineDefinition twoStages() {
        new PipelineDefinition('1', new AutonomyLimits(1), [
            stage('build'),
            stage('deploy')
        ])
    }

    private static StageDefinition stage(String name) {
        new StageDefinition(name, 'purpose', [], [],
        new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model-x', [:]),
        'instructions.md', [], new AutonomyLimits(1), AdvancementMode.AUTO)
    }
}
