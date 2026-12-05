package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.EnvironmentRoundSnapshot
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.app.port.agent.RoundClose
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.fake.RoundStates
import com.github.oinsio.gnomish.sandbox.ExecCommand
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.sandbox.StderrPolicy
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.sandbox.environment.GuardImageAvailability
import com.github.oinsio.gnomish.sandbox.environment.OwnershipMode
import com.github.oinsio.gnomish.testfixtures.TestLaws
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import spock.lang.IgnoreIf
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

/**
 * FR8, G5 and design D18, D19 of harden-verification-integrity (task 4.2a), on a real Docker daemon:
 * the round's state commit is built from objects in the factory clone, so it lands while the round
 * box is stopped, and nothing a process left in the box did after the snapshot was harvested — a
 * changed file, a staged path, a commit — reaches the branch.
 */
@Timeout(value = 300, unit = TimeUnit.SECONDS)
@IgnoreIf(
value = {
    !GuardImageAvailability.available()
},
reason = 'Docker daemon or guard image unavailable — Docker is a dev/CI prerequisite for the container E2E layer')
class StateCommitStoppedBoxE2ESpec extends Specification implements BareGitRepoFixture {

    @TempDir
    Path tempDir

    Path cloneDir
    def gitRunner = new GitProcessRunner()
    String taskId

    def setup() {
        cloneDir = initWorkingRepo(tempDir, 'stopped-box-project')
        commit(cloneDir, 'seed.txt', 'seed')
        addOrigin(cloneDir, tempDir)
    }

    def cleanup() {
        if (taskId != null) {
            ContainerE2eDocker.removeTaskObjects(taskId)
        }
    }

    private static void run(TaskExecutionEnvironment box, String script) {
        def handle = box.exec(new ExecCommand(['sh', '-c', script], [:], null, StderrPolicy.MERGED))
        handle.output().stream().readAllBytes()
        assert handle.waitForExit() == 0
    }

    private String git(String... args) {
        gitOutput(cloneDir, args)
    }

    // Scenario: git/git-task-persistence / A process left in the box cannot alter the round's record
    def "FR8: the state commit lands while the round box is stopped, and nothing done in the box after the snapshot reaches it"() {
        given: 'a sandboxed task whose round wrote its work and was snapshotted and harvested'
        taskId = "CTN-STOP-${System.nanoTime() % 100000}"
        def sandbox = new SandboxProperties(FakeAgentSandboxImage.ensureBuilt('plain-round'), null, null, null, [], false,
        null, null, null, null, null, null)
        def support = ContainerSupportFixture.direct(cloneDir, taskId, sandbox, new FactoryProperties(null, null, null, null),
                OwnershipMode.MANUAL, ClaimEpochSource.NONE)
        support.taskRepository().createTask(new TaskContext(taskId, UntrustedText.tracker('title'), UntrustedText.tracker('body'),
                List.<Decision> of()), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD),
                TaskState.atStageStart('work'))
        def branch = TaskIdSanitizer.branchName(taskId)
        def box = support.roundBox().first(TestLaws.empty())
        run(box, 'echo done > output.txt')
        def rounds = support.pieces(null, TestLaws.empty()).rounds()
        rounds.open(RoundToken.of(git('rev-parse', branch)))
        def snapshot = new EnvironmentRoundSnapshot(box, gitRunner, cloneDir, rounds).snapshot(taskId, 'work', 0, RoundClose.VERIFIABLE)

        and: 'a process the round left changes a file, stages a factory path and commits, then the owner stops the box'
        run(box, 'echo tampered > output.txt && mkdir -p .gnomish-task && echo forged > .gnomish-task/task.json' +
                ' && git add -A && git -c core.hooksPath= commit -qm daemon')
        def boxName = ContainerE2eDocker.named('box', taskId)
        ContainerE2eDocker.stop(boxName)
        assert !ContainerE2eDocker.containerRunning(boxName)

        when: 'the round is persisted after its checks'
        def key = new AttemptKey(taskId, 'work', 0)
        support.persistence().persist(taskId, RoundStates.recorded(key), new ToolTrace(key, []))

        then: 'the state commit landed with its register on the snapshot, changing only the two factory paths'
        def tip = git('rev-parse', branch)
        git('rev-parse', 'refs/gnomish-factory/' + TaskIdSanitizer.sanitize(taskId)) == tip
        git('rev-parse', tip + '^') == snapshot
        git('diff-tree', '-r', '--name-only', '--no-commit-id', snapshot, tip).readLines() as Set ==
                [
                    '.gnomish-task/state.json',
                    '.gnomish-task/attempts/work/0/trace.jsonl'
                ] as Set

        and: 'nothing of the process\'s change reached the branch'
        git('show', tip + ':output.txt') == 'done'
        !git('log', '--format=%s', branch).readLines().contains('daemon')

        and: 'the box stayed stopped'
        !ContainerE2eDocker.containerRunning(boxName)
    }
}
