package com.github.oinsio.gnomish.adapter.git

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.RegisteredCloneFixture
import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException
import com.github.oinsio.gnomish.app.port.git.RecordedTask
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.*
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR8 of fix-torn-pair-read (design D7): a host resume decides on {@code task.json} and {@code
 * state.json} together, so the store answers both from one reading of the register. The container
 * twin is {@code ContainerRecordedTaskSpec}.
 */
class RecordedTaskReadSpec extends Specification
implements BareGitRepoFixture, RegisteredBranchFixture {

    private static final String TASK = 'PROJ-1'
    private static final String HEAD = 'refs/heads/gnomish/PROJ-1'
    private static final Position.AwaitingApproval GATE = new Position.AwaitingApproval('implement')

    @TempDir
    Path tempDir

    GitProcessRunner runner = new GitProcessRunner()
    Path clone
    Path worktree
    TaskLifecycleStore repository

    def setup() {
        clone = initWorkingRepo(tempDir, 'clone')
        Files.writeString(clone.resolve('a.txt'), 'first')
        commitAll(clone)
        def registered = RegisteredCloneFixture.registered(tempDir.resolve('home'), clone)
        worktree = registered.worktrees().resolve(TASK)
        def state = StartStates.at('implement')
        def gated = new TaskState(GATE, state.visit(), 0, [], state.totals(), ExecutorVersions.none(), [], 0)
        repository = over(runner).taskRepository(registered)
        repository.createTask(new TaskContext(TASK, UntrustedText.tracker('t'), UntrustedText.tracker('b'), []),
        TaskStart.commit(clone, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), gated)
        repository.apply(TASK, new RunCommand.End(
                        RecordedOutcome.of(new TaskOutcome.Paused(gated, FinalContextFixture.ANY, 'implement')), TrackerWrite.OWED))
    }

    def "FR8: a closing commit that lands while a host resume reads changes neither document"() {
        given: 'a human approval that lands right after the reader found the register'
        def git = new ActsAfterGitCall(runner, { List<String> argv ->
            argv.first() == 'rev-parse'
        }, {
            repository.apply(TASK, new RunCommand.Approve(GATE, definition()))
        })

        when:
        def read = over(git).readRecordedTask(worktree, TASK).get()

        then: 'both documents are the ones of the parked commit'
        git.hasActed()
        read.state().get().position() == GATE
        read.record().outcome() == new RecordedOutcome.Paused('implement')

        and: 'the next read answers both documents of the approval'
        def next = over(runner).readRecordedTask(worktree, TASK).get()
        next.state().get().position() == new Position.AtStage('verify')
        next.record().outcome() == null
    }

    def "FR8: a registered commit with no state.json answers the record and no state"() {
        given: 'a commit of the branch from before the first commit carried a state'
        gitOutput(worktree, 'rm', '--quiet', '.gnomish-task/state.json')
        gitOutput(worktree, '-c', 'user.email=g@b.c', '-c', 'user.name=g', 'commit', '-m', 'no state')
        registerTip(clone, TASK)

        when:
        RecordedTask read = null
        def events = LogCaptureSupport.capture(GitShowTip, Level.DEBUG) {
            read = over(runner).readRecordedTask(worktree, TASK).get()
        }

        then:
        read.record().context().taskId() == TASK
        read.state().isEmpty()

        and: "git's reason for the empty answer is kept"
        events.any {
            it.formattedMessage.contains('.gnomish-task/state.json') && it.formattedMessage.contains('reading as absent')
        }

        and: 'a resume starts the first stage'
        read.stateOrStart(definition()) == TaskState.atStart(definition())
    }

    // An unreadable state read as "no state" would send a task with recorded rounds back to its first stage.
    def "FR8: a state.json git cannot read is refused by #reader, never answered as absent"() {
        given: 'a clone that lost the object of the recorded state'
        def blob = gitOutput(clone, 'rev-parse', HEAD + ':.gnomish-task/state.json')
        assert clone.resolve('.git/objects').resolve(blob.take(2)).resolve(blob.drop(2)).toFile().delete()

        when:
        read(over(runner), worktree)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains(registeredId(clone, TASK) + ':.gnomish-task/state.json')

        where:
        reader | read
        'the read of both documents' | { GitTaskStore store, Path at ->
            store.readRecordedTask(at, TASK)
        }
        'the read of the state alone' | { GitTaskStore store, Path at ->
            store.readRecordedState(at, TASK)
        }
    }

    private static GitTaskStore over(GitRunner git) {
        new GitTaskStore(git, ClaimEpochSource.NONE, VirtualTimeGitRetries.gitInfrastructure(), new VirtualClock())
    }

    private static PipelineDefinition definition() {
        new PipelineDefinition('1', new AutonomyLimits(5), [
            stageOf('implement', AdvancementMode.MANUAL),
            stageOf('verify', AdvancementMode.AUTO)
        ])
    }

    private static StageDefinition stageOf(String name, AdvancementMode mode) {
        new StageDefinition(name, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [], new AutonomyLimits(5), mode)
    }
}
