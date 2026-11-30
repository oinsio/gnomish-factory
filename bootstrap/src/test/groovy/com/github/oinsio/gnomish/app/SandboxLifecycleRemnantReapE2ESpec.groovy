package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.FixtureGitConfig
import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.app.sandboxlifecycle.OwnershipFixture
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepOwnership
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.sandbox.AdapterBinding
import com.github.oinsio.gnomish.sandbox.BindingNames
import com.github.oinsio.gnomish.sandbox.CapabilityPassport
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.sandbox.Segment
import com.github.oinsio.gnomish.sandbox.environment.GuardImageAvailability
import com.github.oinsio.gnomish.sandbox.environment.OwnershipMode
import com.github.oinsio.gnomish.sandbox.environment.StampFixture
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.InstantSource
import java.util.concurrent.TimeUnit
import spock.lang.IgnoreIf
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

/**
 * FR5/NFR-C1 of add-serve-sandbox-lifecycle against a real daemon: an aged network remnant — one
 * whose box, guard and volume are all gone — is reaped by age. The container half of the sweep is
 * covered by {@code SandboxLifecycleZombieE2ESpec}; this spec's own job is the remnant half, whose
 * age comes from a different {@code docker inspect} field per object kind ({@code {{.CreatedAt}}}
 * on a volume, {@code {{json .Created}}} on a network) — a difference only a real daemon can
 * settle, since the network's field is a Go {@code time.Time} whose default rendering is not
 * RFC3339 at all. A volume remnant is left to the unit specs: its disposal cascades to the
 * network, so the two together cannot isolate either object's own timestamp reading.
 *
 * <p>Docker- and guard-image-gated: skips cleanly with no daemon or no pullable mitmproxy image.
 *
 * <p>Implements FR5, NFR-C1 of add-serve-sandbox-lifecycle.
 */
@Timeout(value = 180, unit = TimeUnit.SECONDS)
@IgnoreIf(
value = {
    !GuardImageAvailability.available()
},
reason = 'Docker daemon or guard image unavailable — Docker is a dev/CI prerequisite for the container E2E layer')
class SandboxLifecycleRemnantReapE2ESpec extends Specification implements BareGitRepoFixture, AppAssemblyFixture {

    @TempDir
    Path tempDir

    String taskId

    def cleanup() {
        if (taskId != null) {
            ContainerE2eDocker.removeTaskObjects(taskId)
        }
    }

    private static StageDefinition stage() {
        new StageDefinition(
                'work', 'purpose', [], [],
                new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model-x', [:]),
                'instructions.md', [], new AutonomyLimits(3), AdvancementMode.AUTO)
    }

    private static List<Segment> segments() {
        [
            new Segment(new AdapterBinding(BindingNames.CONTAINER, CapabilityPassport.container()), [stage()])
        ]
    }

    private Path cloneWithOrigin(String name) {
        def dir = initWorkingRepo(tempDir, name)
        Files.createDirectories(dir.resolve('.gnomish'))
        Files.writeString(dir.resolve('.gnomish/instructions.md'), 'build it\n')
        commitAll(dir)
        addRemote(dir, 'origin', "https://example.invalid/org/${name}.git")
        dir
    }

    // FR5, NFR-C1: a network left alone — its box, guard and volume already gone — is reaped by
    // age. Its created-at comes from `docker network inspect` on a Go time.Time field, whose
    // default rendering is not RFC3339; when that value failed to parse, the network reached NO
    // verdict at all and was neither reaped nor reported, leaking one network per task forever.
    def "an aged network-only remnant is reaped, not silently skipped"() {
        given: 'a materialized box, then container, guard and volume all removed — the network alone survives'
        def image = FakeAgentSandboxImage.ensureBuilt('plain-round')
        def tinyAges = new SandboxProperties(image, null, null, null, [], false, null,
        Duration.ofMillis(1), Duration.ofMillis(1), Duration.ofHours(24))
        def project = cloneWithOrigin('remnant-project')
        taskId = "CTN-REMNANT-${System.nanoTime() % 100000}"
        def support = ContainerSupportFixture.direct(project, taskId, segments(), tinyAges,
                new FactoryProperties(null, null, null, null), OwnershipMode.TRACKED, StampFixture.HELD)
        // These specs point origin at an unreachable host on purpose — the URL is what project
        // identity is derived from, and nothing here pushes. The branch's own first push is
        // load-bearing now (FR7 of harden-task-branch-contract), so it is created while the clone
        // has no origin at all and the remote is restored right after.
        def originUrl = gitOutput(project, 'remote', 'get-url', 'origin').trim()
        FixtureGitConfig.removeRemote(project, 'origin')
        support.taskRepository().createTask(new TaskContext(taskId, UntrustedText.tracker('title'), UntrustedText.tracker('body'), List.<Decision> of()), TaskStart.commit(project, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), TaskState.atStageStart('build'))
        addRemote(project, 'origin', originUrl)
        support.lease().environmentFor('work')
        def network = ContainerE2eDocker.named('net', taskId)
        assert ContainerE2eDocker.containerRunning(ContainerE2eDocker.named('box', taskId))
        ContainerE2eDocker.removeContainer(ContainerE2eDocker.named('box', taskId))
        ContainerE2eDocker.removeContainer(ContainerE2eDocker.named('guard', taskId))
        ContainerE2eDocker.removeVolume(ContainerE2eDocker.named('vol', taskId))
        assert ContainerE2eDocker.taskObjects(taskId) == [network]
        // Docker timestamps have sub-second precision but the host clock may lag; a real sleep
        // keeps the remnant reliably past the 1ms thresholds above regardless of rounding.
        Thread.sleep(1500)

        when: 'a sweep tick evaluates the host with a liveness verdict that omits this task'
        // real-time-wiring: a real Docker daemon stamps the boxes' creation on the wall clock, and the
        //     pass ages them against its clock; the end-to-end layer needs the same time.
        def summary = SandboxLifecyclePassFactory.create(tinyAges, new FactoryProperties(null, null, null, null), InstantSource.system())
                .run(project, OwnershipFixture.holding())

        then: 'the network is gone, and the pass reported the verdict that removed it'
        summary == 'sweep: 1 disposed-aged'
        ContainerE2eDocker.taskObjects(taskId).isEmpty()
    }
}
