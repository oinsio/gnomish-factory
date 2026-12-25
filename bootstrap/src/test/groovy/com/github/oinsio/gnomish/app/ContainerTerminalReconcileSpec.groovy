package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.FactoryRegisterRead
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.adapter.git.OriginReconciliation
import com.github.oinsio.gnomish.adapter.git.SnapshotTipCheck
import com.github.oinsio.gnomish.adapter.git.TaskBranchRefs
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.serve.SandboxLifecyclePass
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.gitobjects.GitObjectsException
import com.github.oinsio.gnomish.gitobjects.RefTables
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.sandbox.environment.ScriptedSandboxDocker
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR12 of fix-torn-pair-read (design D11): the local tip a container run's terminal boundary
 * reconciles from. {@link ContainerTipReader#localTip} never answers "no tip" for a ref store it
 * could not read, and both terminal boundaries skip the reconcile on that refusal: it is a safety
 * net behind a recorded outcome, so it leaves a DEBUG line and fails nothing.
 */
class ContainerTerminalReconcileSpec extends Specification implements BareGitRepoFixture {

    static final String TASK = 'T-1'
    static final String HEAD = TaskBranchRefs.head(TASK)

    @TempDir
    Path tempDir

    def runner = new GitProcessRunner()
    Path cloneDir
    Path origin
    GitObjects gitObjects
    ContainerTipReader reader
    List<RunCommand> applied = []

    def setup() {
        cloneDir = initTaskWorkingRepo(tempDir, TASK)
        origin = initBareRepo(tempDir, 'origin.git')
        addRemote(cloneDir, 'origin', origin.toString())
        gitObjects = GitObjects.open(cloneDir.resolve('.git'), Files.createDirectories(tempDir.resolve('index')))
        reader = readerOf(TASK)
    }

    private ContainerTipReader readerOf(String taskId) {
        new ContainerTipReader(new FactoryRegisterRead(runner), new SnapshotTipCheck(runner, cloneDir), gitObjects, cloneDir, taskId)
    }

    /** The terminal boundary over a store that breaks the clone's refs once the outcome is recorded. */
    private ContainerRunTermination termination() {
        def sandbox = new SandboxProperties('gnomish/img', null, null, null, [], false, null, null, null, null, null, null)
        def environments = new ScriptedSandboxDocker().environments('t-1', cloneDir, sandbox, tempDir.resolve('guard'))
        def rounds = new ContainerRounds(runner, cloneDir, TASK, environments, gitObjects, ClaimEpochSource.NONE, null)
        def store = Stub(TaskLifecycleStore) {
            apply(TASK, _ as RunCommand) >> { String id, RunCommand command ->
                applied << command
                breakRefStore()
                null
            }
        }
        new ContainerRunTermination(
                SandboxLifecyclePass.NONE, rounds, store, reader, new OriginReconciliation(runner), cloneDir, TASK)
    }

    private void breakRefStore() {
        RefTables.cutInHalf(cloneDir.resolve('.git'))
    }

    def "FR12: the local tip is the branch's commit, and empty for a branch the clone does not hold"() {
        expect:
        reader.localTip().get().hex() == currentHead(cloneDir)
        readerOf('OTHER').localTip().isEmpty()
    }

    // Scenario: git/git-task-persistence / A tag of the same name does not stand in for a missing ref
    def "FR12: a tag called by the branch's full name is not the local tip"() {
        given:
        gitOutput(cloneDir, 'tag', TaskBranchRefs.head('OTHER'), currentHead(cloneDir))

        expect:
        readerOf('OTHER').localTip().isEmpty()
    }

    // Scenario: git/git-task-persistence / A ref store that cannot be opened hides no ref
    def "FR12: the local tip of a clone whose ref store cannot be opened is refused, never 'no tip'"() {
        given:
        breakRefStore()

        when:
        reader.localTip()

        then:
        def refused = thrown(GitObjectsException)
        refused.message.startsWith("could not read ${HEAD}: git show-ref exited 1: error: ")
    }

    def "FR12: #boundary over a local tip that cannot be read skips the reconcile with a DEBUG trace and does not fail"() {
        given:
        def boundaries = termination()
        def logs = LogCaptureSupport.attach(ContainerRunTermination, Level.DEBUG)
        def reconciled = LogCaptureSupport.attach(OriginReconciliation, Level.DEBUG)

        when:
        run.call(this, boundaries)

        then:
        noExceptionThrown()
        applied.size() == recorded

        and: 'one line names the task, the touchpoint and the reason'
        logs.list.size() == 1
        def line = logs.list[0]
        line.level == Level.DEBUG
        line.formattedMessage.contains('taskId=' + TASK)
        line.formattedMessage.contains('branch=gnomish/' + TASK)
        line.formattedMessage.contains('touchpoint=terminal-boundary')
        line.throwableProxy.message.startsWith("could not read ${HEAD}: git show-ref exited 1: error: ")

        and: 'nothing was compared or pushed'
        reconciled.list.empty
        gitOutput(origin, 'for-each-ref').empty

        cleanup:
        logs.detach()
        reconciled.detach()

        where:
        boundary | recorded | run
        'completeAndDispose' | 1 | { ContainerTerminalReconcileSpec spec, ContainerRunTermination t ->
            t.completeAndDispose(new TaskOutcome.Completed(StartStates.at('build'), FinalContextFixture.ANY))
        }
        'keepStopped' | 0 | { ContainerTerminalReconcileSpec spec, ContainerRunTermination t ->
            spec.breakRefStore()
            t.keepStopped()
        }
    }
}
