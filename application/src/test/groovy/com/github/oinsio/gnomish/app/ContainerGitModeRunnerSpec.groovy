package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException
import com.github.oinsio.gnomish.app.port.git.TaskBranchGit
import com.github.oinsio.gnomish.app.port.git.TaskGit
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore
import com.github.oinsio.gnomish.app.port.git.TaskStoreGit
import com.github.oinsio.gnomish.app.port.git.TaskWorktreeGit
import com.github.oinsio.gnomish.app.port.run.SandboxRunSupport
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.fake.FakeWorkspace
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedExecutor
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR6, FR7, UX1 of add-git-workflow in container mode: {@code gnomish run --sandbox} on a FRESH
 * task. The container twin of {@code GitModeRunner} — hooks neutralized on the clone, the banner
 * naming the branch AND the environment (the operator's two handles on a sandboxed run), the task
 * created over BARE objects before any environment materializes, then the shared terminal drive.
 *
 * <p>Driven through ports only (design D13(c) of split-into-modules): {@code SandboxRunSupport} and
 * its factory are interfaces, so no container is ever started.
 *
 * <p>Added by task 8.7 of split-into-modules.
 */
class ContainerGitModeRunnerSpec extends Specification implements RunChainFakes, StdoutCaptureFixture {

    private static final TaskContext CONTEXT = new TaskContext('PROJ-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), List.<Decision> of())

    TaskBranchGit branches = Mock(TaskBranchGit)
    TaskLifecycleStore taskRepository = Mock(TaskLifecycleStore)
    SandboxRunSupport support = Mock(SandboxRunSupport)
    ScriptedExecutor executor = new ScriptedExecutor([completedRound()])

    def setup() {
        support.taskRepository() >> taskRepository
        support.persistence() >> new InMemoryAttemptPersistence()
        support.workspace() >> new FakeWorkspace()
        support.pieces(_, _) >> null
        support.readFinalState() >> TaskState.atStageStart('build')
    }

    private String run(String base = null) {
        def runner = new ContainerGitModeRunner(assemblyRunningLoop(executor),
                new TaskGit(Stub(TaskStoreGit), branches, Stub(TaskWorktreeGit), new ClaimEpochBook()), { _c, _t, _def, _cred ->
                    support
                } as ContainerSupportFactory,
                liveConsole())
        def originalOut = System.out
        def captured = new ByteArrayOutputStream()
        System.out = new PrintStream(captured, true, 'UTF-8')
        try {
            runner.run(new RunOrder(CLONE_DIR, base, completingPipeline(), false), CONTEXT, TaskState.atStageStart('build'))
        } finally {
            System.out = originalOut
        }
        captured.toString('UTF-8')
    }

    // UX1: a sandboxed run has TWO places the operator may need to look — the branch and the task
    // environment — so the banner names both, before anything materializes.
    def "checks the clone's ref backend and prints the branch and environment banner before running"() {
        when:
        def output = run()

        then:
        1 * branches.requireRefFormat(CLONE_DIR)

        and:
        output.contains('container mode: branch gnomish/PROJ-1')
        output.contains('container mode: environment PROJ-1')
    }

    // FR6, FR7: the task is created over bare objects — before any environment exists — and the run
    // then goes through the shared terminal drive to a clean disposal.
    def "creates the task over bare objects, then drives the run to a clean disposal"() {
        when:
        run()

        then:
        1 * taskRepository.createTask({
            it.taskId() == 'PROJ-1'
        }, LAW_COMMIT, new BasePin('HEAD', null, BaseRule.LOCAL_HEAD), _)

        and:
        1 * support.sweepOrphans()
        1 * support.completeAndDispose(_ as TaskOutcome.Completed)
        executor.requests.size() == 1
    }

    // FR6, FR15, design D7: the branch always starts at the peeled law commit, and the resolved ref
    // — the raw --base, or the clone's HEAD when there is none — travels beside it as the pin.
    def "starts the branch at the law commit and pins the resolved ref (#base)"() {
        when:
        run(base)

        then:
        1 * taskRepository.createTask(_, LAW_COMMIT, new BasePin(expected, null, expectedRule), _)

        where:
        base || expected | expectedRule
        null || 'HEAD' | BaseRule.LOCAL_HEAD
        'release/1.2' || 'release/1.2' | BaseRule.EXPLICIT_ARGUMENT
    }

    // FR7: on a FRESH run, a creation failure names an operator mistake — the same remap as the host
    // path, so the exit code and the guidance do not depend on which mode was used.
    def "remaps a creation failure into the same usage error the host path raises"() {
        given:
        taskRepository.createTask(_, _, _, _) >> {
            throw new GitTaskRepositoryException('PROJ-1', TaskLifecycleEvent.STARTED, 'branch exists', UntrustedText.factory('x'))
        }

        when:
        run()

        then:
        def ex = thrown(UsageException)
        ex.message.startsWith('could not start git-mode task "PROJ-1"')
        ex.message.contains('--resume')

        and: 'and no environment was ever started'
        0 * support.firstBox(_)
        0 * support.sweepOrphans()
    }

    // Scenario: sandbox/execution-environment / A refused image releases the claimed task
    // FR14, NFR-R2 of add-sandbox-base-image (design D22): the first box is live before the engine,
    // so a #kind refusal leaves the run (exit 8 through RunExitCodeMapper) instead of parking it.
    def "a #kind refusal of the first box leaves the run after the branch exists, and the engine never runs"() {
        given:
        def refusal = OperatorPreconditionRefusalSamples.of(kind)

        when:
        run()

        then:
        1 * taskRepository.createTask(*_)

        then: 'the runner-start sweep first, as before the first box existed (D22)'
        1 * support.sweepOrphans()

        then:
        1 * support.firstBox(_) >> { throw refusal }
        def ex = thrown(RuntimeException)
        ex.is(refusal)
        executor.requests.isEmpty()

        where:
        kind << OperatorPreconditionRefusalSamples.kinds()
    }

    // D22: any other early failure is the first round's, which meets it again as cannot-execute.
    def "a first-box failure that is no precondition is left to the first round, and the engine runs"() {
        when:
        run()

        then:
        1 * support.firstBox(_) >> {
            throw new IllegalStateException('create network failed')
        }
        executor.requests.size() == 1
    }
}
