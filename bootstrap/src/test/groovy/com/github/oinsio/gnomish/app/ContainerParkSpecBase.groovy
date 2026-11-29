package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonDto
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.e2e.gitea.GiteaContainerFixture
import com.github.oinsio.gnomish.sandbox.AdapterBinding
import com.github.oinsio.gnomish.sandbox.BindingNames
import com.github.oinsio.gnomish.sandbox.CapabilityPassport
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.sandbox.Segment
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.TempDir

/**
 * The world of a container-mode {@code gnomish run} that parks (design D8 of make-run-headless): a
 * factory clone with a Gitea repository as its real remote, the fresh run and the resume over the
 * production container support, and the readings every park spec takes — the tip's {@code task.json},
 * both replicas' tips, the box name. {@code RunParkRecordingContainerE2ESpec} drives the boundaries
 * through it; {@code RunParkKillPointContainerE2ESpec} the kill windows between them.
 *
 * <p>The concrete spec carries the Docker gate and the timeout: a world is what it reads, not when it
 * may run.
 */
abstract class ContainerParkSpecBase extends Specification implements BareGitRepoFixture, AppAssemblyFixture {

    private static final String TASK_JSON = '.gnomish-task/task.json'

    @Shared
    @AutoCleanup('stop')
    GiteaContainerFixture gitea = new GiteaContainerFixture()

    @TempDir
    Path tempDir

    Path cloneDir
    String originUrl
    String taskId

    def setupSpec() {
        gitea.start()
    }

    def setup() {
        cloneDir = initWorkingRepo(tempDir, 'container-project')
        Files.createDirectories(cloneDir.resolve('.gnomish'))
        Files.writeString(cloneDir.resolve('.gnomish/instructions.md'), 'build it\n')
        commitAll(cloneDir)
        originUrl = gitea.createRepository("run-park-${System.nanoTime()}")
        addRemote(cloneDir, 'origin', originUrl)
        gitExitCode(cloneDir, 'push', 'origin', 'HEAD:refs/heads/main')
    }

    def cleanup() {
        if (taskId != null) {
            ContainerE2eDocker.removeTaskObjects(taskId)
        }
    }

    static List<Segment> segments(PipelineDefinition pipeline) {
        [
            new Segment(new AdapterBinding(BindingNames.CONTAINER, CapabilityPassport.container()), pipeline.stages())
        ]
    }

    /** The box image every run of this world uses; a world whose checks run a program in the box widens it. */
    SandboxProperties sandbox() {
        new SandboxProperties(FakeAgentSandboxImage.ensureBuilt('plain-round'), null, null, null, [], false, null, null, null, null)
    }

    /**
     * The installation settings every run of this world is built with: the fake agent's binary. A
     * world whose checks need more of the operator (an in-process egress scope) widens them.
     */
    FactoryProperties factoryProperties() {
        testProperties(agentCliBinary: FakeAgentSandboxImage.BINARY)
    }

    /**
     * A fresh container run of {@code pipeline} for {@link #taskId}, dying at {@code killPoint} of its
     * park when one is named — otherwise the real boundary runs to its exit.
     */
    void freshRun(PipelineDefinition pipeline, RunKillPoint killPoint = null) {
        freshRunOver(pipeline) { ContainerSupportFactory support ->
            killPoint == null ? support : RunKills.killedAt(killPoint, support)
        }
    }

    /** A fresh container run of {@code pipeline} for {@link #taskId} over the supports {@code dying} makes of the real ones. */
    void freshRunOver(PipelineDefinition pipeline, Closure<ContainerSupportFactory> dying) {
        def factoryProps = factoryProperties()
        def git = TaskGitFixture.real()
        def support = ContainerSupportFixture.real(git.epochs(), sandbox(), factoryProps)
        new ContainerGitModeRunner(newAssembly(factoryProps), git, dying.call(support), LiveConsoleIO.onStdout())
                .run(new RunOrder(cloneDir, null, pipeline, false), segments(pipeline),
                new TaskContext(taskId, UntrustedText.tracker('title'), UntrustedText.tracker('body'), List.<Decision> of()),
                TaskState.atStageStart('work'))
    }

    /** The container resume of {@link #taskId} through the real runner chain, over {@code clone}. */
    void resume(PipelineDefinition pipeline, Path clone = cloneDir) {
        def factoryProps = factoryProperties()
        def git = TaskGitFixture.real()
        new ContainerResumeRunner(newAssembly(factoryProps), git, 'taskId',
                ContainerSupportFixture.real(git.epochs(), sandbox(), factoryProps))
                .run(new RunOrder(clone, null, pipeline, false), taskId, null, segments(pipeline))
    }

    String branch() {
        "gnomish/${taskId}"
    }

    String boxName() {
        ContainerE2eDocker.named('box', taskId)
    }

    /** The factory clone's tip {@code task.json}. */
    TaskJsonDto tipTask() {
        TaskJsonMapper.readDto(UntrustedText.branchDocument(gitOutput(cloneDir, 'show', "${branch()}:${TASK_JSON}")))
    }

    String localTip() {
        gitOutput(cloneDir, 'rev-parse', branch())
    }

    /** What the real remote holds for the task branch, read through a fresh clone of it. */
    String originTip() {
        def probe = tempDir.resolve("origin-${System.nanoTime()}")
        seedClone(tempDir, originUrl, probe)
        fetchFromOrigin(probe, "refs/heads/${branch()}:refs/remotes/origin/${branch()}")
        gitOutput(probe, 'rev-parse', "origin/${branch()}")
    }
}
