package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.GitAttemptPersistence
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.adapter.git.GitTaskRepository
import com.github.oinsio.gnomish.adapter.git.HostRoundPersistence
import com.github.oinsio.gnomish.adapter.git.ServiceCommitMessages
import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolCall
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.fake.RoundStates
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import org.slf4j.MDC
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR8, FR10, M1 of add-git-workflow: the full "kill -9 at any point -> --resume completes the
 * task" narrative on local bare repos — one full round durably committed, a simulated process
 * death mid-round (uncommitted leftovers, no round-closing persist), a fresh process resuming
 * via the same {@code --resume} code path {@link GitResumeRunner} drives, the default salvage
 * path committing the leftovers as a service commit that is NOT counted as a round in {@code
 * state.json}, and the task going on to complete a further round.
 *
 * <p>Reuses {@link BareGitRepoFixture} (task 2.1) and composes the same production adapters
 * the resume-runner specs exercise individually — this spec's contribution is the explicit
 * end-to-end chain plus the "salvage commit does not inflate state.json's attempts" assertion
 * task 6.2 calls for, which no existing spec checks directly.
 */
class GitKillResumeSalvageCompletionSpec extends Specification implements BareGitRepoFixture, AppAssemblyFixture {

    @TempDir
    Path tempDir

    Path cloneDir
    RegisteredClone registeredClone
    def gitRunner = new GitProcessRunner()

    def setup() {
        cloneDir = initWorkingRepo(tempDir, 'my-project')
        Files.createDirectories(cloneDir.resolve('.gnomish'))
        Files.writeString(cloneDir.resolve('.gnomish/instructions.md'), 'build it\n')
        commitAll(cloneDir, 'init')
        registeredClone = RegisteredCloneFixture.registered(tempDir.resolve('home'), cloneDir)
    }

    def cleanup() {
        MDC.remove('taskId')
    }

    private static StageDefinition stage() {
        new StageDefinition(
                'build', 'purpose', [], [],
                new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model-x', [:]),
                'instructions.md', [],
                new AutonomyLimits(3), AdvancementMode.AUTO)
    }

    private static PipelineDefinition pipeline() {
        new PipelineDefinition('1', new AutonomyLimits(3), [stage()])
    }

    /** The lifecycle store as production assembles it, so every seeded commit is registered (D13). */
    private TaskLifecycleStore repository() {
        TaskGitFixture.realClaimless().store().taskRepository(registeredClone)
    }

    private Path expectedWorktree(String taskId) {
        registeredClone.worktrees().resolve(taskId)
    }

    /** The gnome is the fake agent playing {@code plain-round}; no operator dialog is reached, so stdin is empty. */
    private GitResumeRunner newResumeRunner() {
        new GitResumeRunner(
                newAssembly(new ByteArrayInputStream(new byte[0]), System.out, FakeAgentSupport.propertiesFor('plain-round')),
                TaskGitFixture.real(), registeredClone, 'taskId')
    }

    /** Persists one real round via GitAttemptPersistence so state.json exists, as a live task would. */
    private void persistOneRound(String taskId, TaskState state) {
        def worktree = expectedWorktree(taskId)
        def persistence = HostRoundPersistence.over(gitRunner, worktree, taskId, ClaimEpochSource.NONE)
        def trace = new ToolTrace(new AttemptKey(taskId, 'build', 0),
                [
                    new ToolCall(0, 'bash', Instant.parse('2026-07-18T09:00:00Z'), Duration.ofMillis(50))
                ])
        persistence.persist(taskId, RoundStates.withRound(state, trace.key()), trace)
    }

    // FR8, FR10, M1: kill -9 mid-round, then --resume salvages the leftovers into a service commit
    // that is NOT counted as a round in state.json, and the task proceeds to complete a further
    // round — the full chain the success metric describes.
    def "M1: interrupted round is salvaged (not counted as a round) then the task completes"() {
        given: 'a task with one durably committed round, as a live run would leave it'
        def taskId = 'PROJ-100'
        repository().createTask(context(taskId), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('build'))
        persistOneRound(taskId, StartStates.at('build'))
        def worktree = expectedWorktree(taskId)
        def stateBeforeKill = StateJsonMapper.fromDto(
                StateJsonMapper.readDto(UntrustedText.branchDocument(gitOutput(worktree, 'show', 'HEAD:.gnomish-task/state.json'))))
        def branchTipAfterFirstRound = gitOutput(cloneDir, 'rev-parse', "gnomish/${taskId}")

        and: 'the process dies mid-round: gnome work sits uncommitted, no round-closing persist ran'
        Files.writeString(worktree.resolve('half-done.txt'), 'interrupted work')
        assert gitOutput(worktree, 'status', '--porcelain') != ''

        when: 'a fresh process resumes via the same --resume code path, salvaging by default'
        newResumeRunner()
                .run(new RunOrder(cloneDir, null, pipeline(), false), taskId, null)

        then: 'a salvage commit landed directly on top of the first round, ahead of the next round commit'
        def subjects = gitOutput(cloneDir, 'log', '--format=%s', "${branchTipAfterFirstRound}..gnomish/${taskId}")
                .readLines()
        subjects.contains(ServiceCommitMessages.salvage())

        and: 'the salvage commit is the very first new commit after the interrupted round'
        subjects.last() == ServiceCommitMessages.salvage()

        and: 'the salvage commit carries the leftover file'
        def salvageSha = gitOutput(cloneDir, 'log', '--format=%H', "${branchTipAfterFirstRound}..gnomish/${taskId}")
                .readLines().last()
        def salvageStat = gitOutput(cloneDir, 'show', '--stat', salvageSha)
        salvageStat.contains('half-done.txt')

        and: 'the salvage commit is NOT a round: it carries no state.json change at all'
        !salvageStat.contains('.gnomish-task/state.json')

        and: 'the task went on to complete a further round: the branch records a Completed outcome'
        gitExitCode(cloneDir, 'rev-parse', '--verify', "gnomish/${taskId}") == 0
        !Files.exists(worktree)

        and: 'the completion round is a genuinely new round on top of the salvage commit, not a re-run of the first'
        def completedTaskJson = gitOutput(cloneDir, 'show', "gnomish/${taskId}~1:.gnomish-task/task.json")
        TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(completedTaskJson))).outcome() instanceof RecordedOutcome.Completed

        and: 'the round recorded by that completion is the only round.json attempt beyond the pre-kill one — the salvage commit itself never appears as an AttemptRecord in any state.json on the branch'
        def finalRoundStateJson = gitOutput(cloneDir, 'show', "gnomish/${taskId}~2:.gnomish-task/state.json")
        def finalRoundState = StateJsonMapper.fromDto(StateJsonMapper.readDto(UntrustedText.branchDocument(finalRoundStateJson)))
        finalRoundState.attempts().size() == stateBeforeKill.attempts().size() + 1
    }
}
