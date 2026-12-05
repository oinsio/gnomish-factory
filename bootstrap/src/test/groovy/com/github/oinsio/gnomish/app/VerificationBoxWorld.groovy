package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.EgressProperties
import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.check.ShellCommandCheckRunner
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentSource
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.workspace.RecordedAttemptCommitWorkspace
import com.github.oinsio.gnomish.app.workspace.fake.ClosedRounds
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.port.Workspace
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.sandbox.environment.OwnershipMode
import com.github.oinsio.gnomish.testfixtures.TestLaws
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path

/**
 * One task's production container support over a real daemon, for the verification-box specs
 * (design D11 of harden-verification-integrity): a clone with its task branch, the run's support
 * built as the composition root builds it, the run's one check source ({@code pieces}), a command
 * runner over it, and the attempt-commit workspace at the branch tip. The verification box's objects
 * carry the key {@code <taskId>-v}; {@link #cleanup} removes every object of the task.
 */
class VerificationBoxWorld implements BareGitRepoFixture {

    final String taskId
    final Path project
    final ContainerRunSupport support
    final CheckEnvironmentSource checks
    final ShellCommandCheckRunner runner

    VerificationBoxWorld(Path tempDir, String label) {
        def image = FakeAgentSandboxImage.ensureBuilt('plain-round')
        def sandbox = new SandboxProperties(image, null, null, null, [], false, null, null, null, null, null, null)
        taskId = "CTN-${label}-${System.nanoTime() % 100000}"
        project = initWorkingRepo(tempDir, 'verification-box-project')
        Files.createDirectories(project.resolve('.gnomish'))
        Files.writeString(project.resolve('.gnomish/instructions.md'), 'build it\n')
        commitAll(project)
        support = ContainerSupportFixture.direct(project, taskId, sandbox,
                new FactoryProperties(null, null, null, null, null, null, null, null, new EgressProperties(['example.com'], [])),
                OwnershipMode.MANUAL, ClaimEpochSource.NONE)
        support.taskRepository().createTask(
                new TaskContext(taskId, UntrustedText.tracker('title'), UntrustedText.tracker('body'), List.<Decision> of()),
                TaskStart.commit(project, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), TaskState.atStageStart('work'))
        // The branch's first push needs no origin; project identity is derived from the URL added after it.
        addRemote(project, 'origin', 'https://example.invalid/org/verification-box-project.git')
        checks = support.pieces(null, TestLaws.empty()).checkEnvironments()
        runner = new ShellCommandCheckRunner(new VirtualClock()).withEnvironments(checks)
    }

    /** The task branch's tip, the attempt commit the specs verify. */
    String tip() {
        gitOutput(project, 'rev-parse', 'refs/heads/' + TaskIdSanitizer.branchName(taskId))
    }

    /** The engine's workspace of a closed round whose attempt commit is the branch tip. */
    Workspace attempt() {
        new RecordedAttemptCommitWorkspace(ClosedRounds.at(tip()))
    }

    /** The names of every object of the task's verification box that exists now. */
    List<String> verificationObjects() {
        ContainerE2eDocker.taskObjects(taskId + '-v')
    }

    /**
     * The factory labels of each object — {@code box}, {@code guard}, {@code vol}, {@code net} — of
     * the newest box under the verification key, the box's entry carrying its {@code name} too.
     */
    Map<String, Map<String, String>> verificationLabels() {
        labelsUnder(taskId + '-v')
    }

    /** {@link #verificationLabels} under the judge key (FR11 of harden-verification-integrity, D14). */
    Map<String, Map<String, String>> judgeLabels() {
        labelsUnder(taskId + '-j')
    }

    private static Map<String, Map<String, String>> labelsUnder(String key) {
        Map<String, Map<String, String>> objects = ['box', 'guard', 'vol', 'net'].collectEntries {
            [(it): ContainerE2eDocker.factoryLabelsOf(ContainerE2eDocker.named(it, key))]
        }
        objects.box = objects.box + [name: ContainerE2eDocker.named('box', key)]
        objects
    }

    void cleanup() {
        ContainerE2eDocker.removeTaskObjects(taskId)
    }
}
