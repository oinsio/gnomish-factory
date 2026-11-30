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
 * Task 7.4 of add-serve-sandbox-lifecycle (M3, FR8), the second-instance leg: two serve instances
 * working the SAME project share one project identity, so — unlike two different projects, which
 * {@code SandboxLifecycleProjectScopingE2ESpec} proves never see each other at listing time — each
 * instance's sweep DOES list the other's boxes. What keeps them apart is the ownership verdict alone
 * (design D15 of harden-verification-integrity, row 9): instance A's tick lists instance B's claim of
 * the very epoch B's box is stamped with, and must leave B's still-running box alone.
 *
 * <p>The minimum-age guard is deliberately taken out of the picture (thresholds set to 1&nbsp;ms
 * and a real sleep past them), so the box's survival can only be the oracle's doing — the same
 * box, with the same age, is stopped by the very next tick once the verdict stops naming it.
 * {@code SandboxLifecycleLaunchRaceE2ESpec} covers the opposite arrangement: protection by
 * minimum age while the oracle has not observed the claim yet.
 *
 * <p>Docker- and guard-image-gated: skips cleanly with no daemon or no pullable mitmproxy image.
 *
 * <p>Implements M3, FR8 of add-serve-sandbox-lifecycle.
 */
@Timeout(value = 180, unit = TimeUnit.SECONDS)
@IgnoreIf(
value = {
    !GuardImageAvailability.available()
},
reason = 'Docker daemon or guard image unavailable — Docker is a dev/CI prerequisite for the container E2E layer')
class SandboxLifecycleCrossInstanceE2ESpec extends Specification implements BareGitRepoFixture, AppAssemblyFixture {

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

    // FR8, M3: the cross-instance guard is the oracle, not the listing. Instance A's sweep lists
    // instance B's box (same project identity, same Docker host) and spares it solely because the
    // verdict names B's claim as fresh.
    // Scenario: serve/factory-serve / Dead sibling reclaimed without its reboot
    // Scenario: sandbox/sandbox-lifecycle / Freshly claimed task is protected
    def "a sibling instance's claimed box survives this instance's sweep, and is stopped once the claim is gone"() {
        given: 'instance B has a running box for a task it claims, on the shared project identity'
        def image = FakeAgentSandboxImage.ensureBuilt('plain-round')
        // Thresholds at 1ms remove the minimum-age protection entirely, so nothing but the oracle
        // can account for the box surviving the first tick.
        def tinyAges = new SandboxProperties(image, null, null, null, [], false, null,
        Duration.ofMillis(1), Duration.ofMillis(1), Duration.ofHours(24))
        def project = cloneWithOrigin('cross-instance-project')
        taskId = "CTN-SIBLING-${System.nanoTime() % 100000}"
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
        def boxName = ContainerE2eDocker.named('box', taskId)
        assert ContainerE2eDocker.containerRunning(boxName)
        // Docker timestamps have sub-second precision but the host clock may lag; a real sleep puts
        // the box reliably past the 1ms thresholds, so the age guard cannot be what spares it.
        Thread.sleep(1500)
        // real-time-wiring: a real Docker daemon stamps the boxes' creation on the wall clock, and the
        //     pass ages them against its clock; the end-to-end layer needs the same time.
        def pass = SandboxLifecyclePassFactory.create(tinyAges, new FactoryProperties(null, null, null, null), InstantSource.system())

        when: "instance A's tick runs with a verdict naming the sibling's claim as fresh"
        def spared = pass.run(project, OwnershipFixture.asOther([
            OwnershipFixture.claimed(taskId, StampFixture.EPOCH.token())
        ]))

        then: "B's box is untouched — running, with its whole object set intact"
        ContainerE2eDocker.containerRunning(boxName)
        ContainerE2eDocker.taskObjects(taskId).size() == 4 // box + guard + volume + network
        spared.contains('checked-alive')

        when: 'the sibling dies and the next tick sees a verdict that no longer names its claim'
        def swept = pass.run(project, OwnershipFixture.asOther([]))

        then: 'the very same box, at the very same age, is now stopped — the oracle was the guard'
        !ContainerE2eDocker.containerRunning(boxName)
        swept.contains('stopped-orphan')
    }
}
