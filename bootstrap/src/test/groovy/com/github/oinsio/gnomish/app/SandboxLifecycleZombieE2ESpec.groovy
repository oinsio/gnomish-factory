package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.app.sandboxlifecycle.OwnershipFixture
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepOwnership
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.e2e.gitea.GiteaContainerFixture
import com.github.oinsio.gnomish.sandbox.AdapterBinding
import com.github.oinsio.gnomish.sandbox.BindingNames
import com.github.oinsio.gnomish.sandbox.CapabilityPassport
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.sandbox.environment.GuardImageAvailability
import com.github.oinsio.gnomish.sandbox.environment.StampFixture
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.InstantSource
import java.util.concurrent.TimeUnit
import spock.lang.AutoCleanup
import spock.lang.IgnoreIf
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

/**
 * Task 7.2 of add-serve-sandbox-lifecycle (M1, NFR-R4, NFR-C1): a container-mode holder killed
 * mid-task leaves a zombie — a running, unowned box. The daemon's sweep tick stops it (never
 * disposes it: volume and network survive), and a later resume salvages the un-harvested work
 * from the surviving volume exactly as after an ordinary keep.
 *
 * <p>The claim-staleness half of "sibling seizes after TTL" (the claim reaper's {@code
 * StalenessMemory} judging a claim's own version stale over two observations spanning the TTL, and
 * removing it) is already proven by that component's own specs and {@code
 * TakeDeathAndRecoverySpecBase} at the host level; duplicating that dance here over real Docker
 * would only slow this spec down without adding coverage. This spec starts from the ownership
 * verdict's input after the removal — no live tenure of the zombie's task, no listed claim of its
 * epoch (design D15 of harden-verification-integrity) — and proves the Docker
 * side of the mechanism the design promises from that verdict onward: stop, not dispose; resume
 * salvages.
 *
 * <p>The "died, box still running" setup mirrors {@code ContainerModeResumeE2ESpec}'s own: instance
 * one dies at an EOF escalation dialog (a legitimate kept-stopped box with real branch state), then
 * the box is restarted and a leftover planted — modelling a hang rather than a clean death, exactly
 * {@code ContainerModeResumeE2ESpec}'s "leftover planted in the kept box" step, repurposed here as
 * the zombie: still running when the sweep finds it.
 *
 * <p>Docker- and guard-image-gated: skips cleanly with no daemon or no pullable mitmproxy image.
 *
 * <p>Implements M1, NFR-R4, NFR-C1 of add-serve-sandbox-lifecycle.
 */
@Timeout(value = 420, unit = TimeUnit.SECONDS)
@IgnoreIf(
value = {
    !GuardImageAvailability.available()
},
reason = 'Docker daemon or guard image unavailable — Docker is a dev/CI prerequisite for the container E2E layer')
class SandboxLifecycleZombieE2ESpec extends Specification implements BareGitRepoFixture, AppAssemblyFixture {

    @Shared
    @AutoCleanup('stop')
    GiteaContainerFixture gitea = new GiteaContainerFixture()

    @TempDir
    Path tempDir

    Path cloneDir
    String taskId

    // Wired per feature, so it gets its own repository — see GiteaContainerFixture's sharing rule.
    String originUrl

    def setupSpec() {
        gitea.start()
    }

    def setup() {
        cloneDir = initWorkingRepo(tempDir, 'zombie-project')
        Files.createDirectories(cloneDir.resolve('.gnomish'))
        Files.writeString(cloneDir.resolve('.gnomish/instructions.md'), 'build it\n')
        commitAll(cloneDir)
        originUrl = gitea.createRepository("zombie-${System.nanoTime()}")
        addRemote(cloneDir, 'origin', originUrl)
        gitOutput(cloneDir, 'push', 'origin', 'HEAD:refs/heads/main')
    }

    def cleanup() {
        if (taskId != null) {
            ContainerE2eDocker.removeTaskObjects(taskId)
        }
    }

    private static StageDefinition stage() {
        new StageDefinition(
                'work', 'purpose', [], [],
                new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model-x', [:]),
                'instructions.md',
                [
                    VerifyChecks.builtin('files_exist', [files: ['output.txt']])
                ],
                new AutonomyLimits(3), AdvancementMode.AUTO)
    }

    private static PipelineDefinition pipeline() {
        new PipelineDefinition('1', new AutonomyLimits(3), [stage()])
    }

    // A minimum age of 1ms: the zombie box in this spec is only seconds old by the time the sweep
    // runs, and the real operator default (2m) exists to protect a slot still mid-launch — not
    // something this spec is proving (that is SandboxLifecycleLaunchRaceE2ESpec's job, task 7.3).
    private static SandboxProperties sandboxProperties(String scenario) {
        new SandboxProperties(FakeAgentSandboxImage.ensureBuilt(scenario), null, null, null, [], false, null,
        Duration.ofMillis(1), Duration.ofDays(7), Duration.ofHours(24), null, null)
    }

    // Unlike ContainerSupportFixture.real() (deliberately manual-owned, for run-mode
    // specs), this spec's zombie must be `tracked` — the mode a liveness-verdict-driven sweep
    // actually governs — mirroring the composition root's own take/serve support
    // (ContainerSupports.takeSupport()).
    private static ContainerSupportFactory trackedContainerSupport(SandboxProperties sandbox, FactoryProperties factory) {
        ContainerSupportFixture.tracked(StampFixture.HELD, sandbox, factory)
    }

    // Scenario: sandbox/sandbox-lifecycle / Abandoned running box is stopped, not destroyed
    // Scenario: sandbox/sandbox-lifecycle / A kept box's guard is aged with its box
    // D18 of fix-egress-denial-channel: the sweep finds the zombie's guard unowned, its key naming a
    //     listed main box, so it stops the guard and keeps it with the box rather than disposing it on
    //     sight; the box's own removal (here by the resume's settlement) takes the guard with it.
    // D20 of harden-verification-integrity: the resume salvages the stopped zombie's volume through a
    //     helper, never starting the box again, and disposes the box after the salvage.
    def "sweep stops a zombie box (never disposes it), and a later resume salvages the surviving volume"() {
        given: 'instance one is killed at its escalation, before the park is recorded — a real kept-stopped box'
        taskId = "CTN-ZMB-${System.nanoTime() % 100000}"
        def sandboxProps = sandboxProperties('decision-then-plain')
        def factoryProps = testProperties(agentCliBinary: FakeAgentSandboxImage.BINARY)
        def instanceOne = new ContainerGitModeRunner(
                newAssembly(new ByteArrayInputStream(new byte[0]), System.out, factoryProps), TaskGitFixture.real(),
                RunKills.killedBeforeParkRecord(trackedContainerSupport(sandboxProps, factoryProps)), LiveConsoleIO.onStdout())

        when:
        instanceOne.run(new RunOrder(cloneDir, null, pipeline(), false),
                new TaskContext(taskId, UntrustedText.tracker('title'), UntrustedText.tracker('body'), List.<Decision> of()),
                TaskState.atStageStart('work'))

        then:
        thrown(RunKills.SimulatedKill)

        and: 'the kept box is stopped, volume and network retained (keep semantics), its guard kept with it'
        def boxName = ContainerE2eDocker.named('box', taskId)
        def guardName = ContainerE2eDocker.named('guard', taskId)
        ContainerE2eDocker.containerExists(boxName)
        !ContainerE2eDocker.containerRunning(boxName)
        ContainerE2eDocker.containerExists(guardName)

        when: 'the box is restarted and a leftover planted — modelling a hang, not a clean death: still running when found'
        ContainerE2eDocker.start(boxName)
        ContainerE2eDocker.execInBox(boxName, 'cd /gnomish/work && echo leftover > leftover.txt')
        assert ContainerE2eDocker.containerRunning(boxName)
        // Docker's StartedAt has second precision; a short real sleep keeps the box's measured age
        // reliably past the 1ms minimum-age threshold above regardless of clock rounding.
        Thread.sleep(1500)

        and: 'the sweep evaluates the host with a liveness verdict that omits this task — the oracle already judged it unowned'
        // real-time-wiring: a real Docker daemon stamps the boxes' creation on the wall clock, and the
        //     pass ages them against its clock; the end-to-end layer needs the same time.
        def pass = SandboxLifecyclePassFactory.create(sandboxProps, new FactoryProperties(null, null, null, null), InstantSource.system())
        def summary = pass.run(cloneDir, OwnershipFixture.holding())

        then: 'the zombie box was stopped — not disposed — volume and network retained'
        summary.contains('stopped')
        ContainerE2eDocker.containerExists(boxName)
        !ContainerE2eDocker.containerRunning(boxName)

        and: 'D18 of fix-egress-denial-channel: the kept box\'s guard is not disposed on sight but stopped and kept with its box'
        ContainerE2eDocker.containerExists(guardName)
        !ContainerE2eDocker.containerRunning(guardName)
        ContainerE2eDocker.taskObjects(taskId).toSet() == [
            boxName,
            guardName,
            ContainerE2eDocker.named('vol', taskId),
            ContainerE2eDocker.named('net', taskId)
        ].toSet() // guard + box + volume + network, all still present

        when: 'a later resume runs from the branch alone'
        new ContainerResumeRunner(newAssembly(factoryProps), TaskGitFixture.real(), 'taskId',
                trackedContainerSupport(sandboxProps, factoryProps))
                .run(new RunOrder(cloneDir, null, pipeline(), false),
                taskId, null)

        then: 'FR2 of make-checkpoint-gate-durable (design D3): the question the dead run never parked is re-raised from the round record'
        thrown(RunParkedException)

        and: 'the leftover was salvaged through a helper and harvested — the un-harvested tail is not lost'
        def branch = "gnomish/${taskId}"
        def salvageSha = gitOutput(cloneDir, 'log', branch, '--format=%H', '--grep', '^gnomish: salvage$')
        salvageSha
        gitOutput(cloneDir, 'ls-tree', '-r', '--name-only', salvageSha).contains('leftover.txt')

        and: 'the zombie box was disposed after its salvage, with its guard, never run again, and no helper is left'
        !ContainerE2eDocker.containerExists(boxName)
        !ContainerE2eDocker.containerExists(guardName)
        ContainerE2eDocker.taskObjects(taskId).every {
            !it.startsWith('gnomish-salvage-') && !it.endsWith(boxName.substring(boxName.lastIndexOf('-')))
        }

        when: 'the operator answers it (the gnome, past its first attempt, plays a plain round)'
        new ContainerResumeRunner(newAssembly(factoryProps), TaskGitFixture.real(), 'taskId',
                trackedContainerSupport(sandboxProps, factoryProps))
                .run(new RunOrder(cloneDir, null, pipeline(), false),
                taskId, 'use the default')

        then: 'no further stop'
        noExceptionThrown()

        and: 'the task completed and the environment is fully disposed'
        def tipTree = gitOutput(cloneDir, 'ls-tree', '-r', '--name-only', branch)
        tipTree.contains('output.txt')
        !tipTree.contains('.gnomish-task/')
        ContainerE2eDocker.taskObjects(taskId).isEmpty()
    }
}
