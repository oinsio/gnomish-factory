package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.git.ActsAfterGitCall
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.FactoryRegisterRead
import com.github.oinsio.gnomish.adapter.git.GitObjectsTaskRepository
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.adapter.git.RegisteredBranchFixture
import com.github.oinsio.gnomish.adapter.git.SnapshotTipCheck
import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.gitobjects.GitObjectsException
import com.github.oinsio.gnomish.gitobjects.MissingObjectException
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR8 of fix-torn-pair-read (design D7): a resume in a box decides on {@code task.json} and {@code
 * state.json} together, so {@link ContainerTipReader} answers both from one reading of the register.
 * The host twin is {@code RecordedTaskReadSpec} of {@code :adapters:git}.
 */
class ContainerRecordedTaskSpec extends Specification implements BareGitRepoFixture, RegisteredBranchFixture {

    private static final String TASK = 'T-1'
    private static final Position.AwaitingApproval GATE = new Position.AwaitingApproval('build')

    @TempDir
    Path tempDir

    def runner = new GitProcessRunner()
    Path cloneDir
    GitObjects gitObjects
    GitObjectsTaskRepository repository

    def setup() {
        cloneDir = initWorkingRepo(tempDir, 'clone')
        Files.writeString(cloneDir.resolve('a.txt'), 'seed\n')
        commitAll(cloneDir)
        gitObjects = GitObjects.open(cloneDir.resolve('.git'), Files.createDirectories(tempDir.resolve('index')))
        repository = new GitObjectsTaskRepository(gitObjects, runner, cloneDir, new VirtualClock(), ClaimEpochSource.NONE)
        def state = StartStates.at('build')
        def gated = new TaskState(GATE, state.visit(), 0, [], state.totals(), ExecutorVersions.none(), [], 0)
        repository.createTask(new TaskContext(TASK, UntrustedText.tracker('t'), UntrustedText.tracker('b'), []),
        TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), gated)
        repository.apply(TASK, new RunCommand.End(
                        RecordedOutcome.of(new TaskOutcome.Paused(gated, FinalContextFixture.ANY, 'build')), TrackerWrite.OWED))
    }

    // Scenario: git/git-task-persistence / A resume in a box reads both documents at one registered commit
    def "FR8: a closing commit that lands while a resume in a box reads changes neither document"() {
        given: 'a human approval that lands right after the reader found the register'
        def git = new ActsAfterGitCall(runner, { List<String> argv ->
            argv.first() == 'rev-parse'
        }, {
            repository.apply(TASK, new RunCommand.Approve(GATE, ParkPipelines.pausing('build', 'test')))
        })

        when:
        def read = readerOver(git).readRecordedTask()

        then: 'both documents are the ones of the parked commit'
        git.hasActed()
        read.state().get().position() == GATE
        read.record().outcome() == new RecordedOutcome.Paused('build')

        and: 'the next read answers both documents of the approval'
        def next = readerOver(runner).readRecordedTask()
        next.state().get().position() == new Position.AtStage('test')
        next.record().outcome() == null
    }

    def "FR8: a registered commit with no state.json answers the record and no state"() {
        given: 'a commit of the branch from before the first commit carried a state'
        registerWithout('.gnomish-task/state.json')

        when:
        def read = readerOver(runner).readRecordedTask()

        then:
        read.record().context().taskId() == TASK
        read.state().isEmpty()

        and: 'a resume starts the first stage'
        read.stateOrStart(ParkPipelines.pausing('build', 'test')) == TaskState.atStart(ParkPipelines.pausing('build', 'test'))
    }

    // An unreadable state read as "no state" would send a task with recorded rounds back to its first
    //     stage; read as a missing document, it would look like a delivered branch to take's resume.
    def "FR8: a state.json git cannot read is refused, never answered as absent"() {
        given: 'a clone that lost the object of the recorded state'
        def blob = gitOutput(cloneDir, 'rev-parse', 'refs/heads/gnomish/T-1:.gnomish-task/state.json')
        assert cloneDir.resolve('.git/objects').resolve(blob.take(2)).resolve(blob.drop(2)).toFile().delete()

        when:
        readerOver(runner).readRecordedTask()

        then:
        def refused = thrown(GitObjectsException)
        !(refused instanceof MissingObjectException)
        refused.message == 'the registered commit carries a state git cannot read'
        refused.cause.message.contains("no blob at '.gnomish-task/state.json' in " + registeredId(cloneDir, TASK))
    }

    def "FR8: a registered commit with no task.json is a missing document, the shape of a delivered branch"() {
        given:
        registerWithout('.gnomish-task')

        when:
        readerOver(runner).readRecordedTask()

        then:
        def missing = thrown(MissingObjectException)
        missing.message.contains('.gnomish-task/task.json')
    }

    private ContainerTipReader readerOver(git) {
        new ContainerTipReader(new FactoryRegisterRead(git), new SnapshotTipCheck(git, cloneDir), gitObjects, cloneDir, TASK)
    }

    /** Registers a commit of the task branch that no longer carries {@code path}. */
    private void registerWithout(String path) {
        gitOutput(cloneDir, 'checkout', '--quiet', 'gnomish/T-1')
        gitOutput(cloneDir, 'rm', '-r', '--quiet', path)
        gitOutput(cloneDir, '-c', 'user.email=g@b.c', '-c', 'user.name=g', 'commit', '-m', 'without ' + path)
        registerTip(cloneDir, TASK)
    }
}
