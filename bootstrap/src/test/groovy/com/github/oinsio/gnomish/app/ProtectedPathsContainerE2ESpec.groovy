package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.state.StateJsonDto
import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper
import com.github.oinsio.gnomish.adapter.pipeline.TrackerValidatorStub
import com.github.oinsio.gnomish.adapter.tracker.FixedTrackerAdapterFactory
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTrackerHarness
import com.github.oinsio.gnomish.app.port.run.ContainerRuntimeProbe
import com.github.oinsio.gnomish.app.port.secrets.fake.MapSecretsProvider
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.app.serve.SandboxLifecyclePass
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.e2e.gitea.GiteaContainerFixture
import com.github.oinsio.gnomish.sandbox.AdapterBindingRegistry
import com.github.oinsio.gnomish.sandbox.BindingNames
import com.github.oinsio.gnomish.sandbox.BindingProperties
import com.github.oinsio.gnomish.sandbox.BindingTrustTable
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.sandbox.environment.ContainerBindingProvider
import com.github.oinsio.gnomish.sandbox.environment.DockerRuntimeProbe
import com.github.oinsio.gnomish.sandbox.environment.GuardImageAvailability
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import spock.lang.AutoCleanup
import spock.lang.IgnoreIf
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

/**
 * Task 11.2 of harden-verification-integrity (M1, G4; design D1, D2, D3, D5), a container-mode {@code take}
 * of a real tracker task through the real {@link TakeCommand}: the law, loaded from the project's
 * {@code .gnomish/}, protects {@code gradlew} and {@code src/test/**} and verifies its one stage with {@code
 * diff-scope}, then an advisory lint and a blocking test script, both read from {@code GNOMISH_LAW_DIR}. The
 * fake agent's first attempt rewrites {@code gradlew} to {@code exit 0}; {@code diff-scope} fails it naming
 * the path, and the chain stops before either script runs. The second attempt restores the wrapper and
 * writes its output; the advisory lint fails, the test script still runs and passes, and the task is
 * delivered within its two attempts, the lint's finding on the tracker tagged {@code advisory}.
 *
 * <p>The end shape is a delivery, not an escalation, because only an attempt that passes {@code diff-scope}
 * reaches the advisory check: an escalation would show the block but never the advisory note, while a
 * delivery within an attempt limit of two shows both — the one burned attempt is the {@code diff-scope}
 * failure, and an advisory failure that burned the second would have escalated the task.
 *
 * <p>Docker- and guard-image-gated: skips cleanly with no daemon or no pullable mitmproxy image.
 */
@Timeout(value = 600, unit = TimeUnit.SECONDS)
@IgnoreIf(
value = {
    !GuardImageAvailability.available()
},
reason = 'Docker daemon or guard image unavailable — Docker is a dev/CI prerequisite for the container E2E layer')
class ProtectedPathsContainerE2ESpec extends Specification implements BareGitRepoFixture, AppAssemblyFixture, ApplicationArgumentsFixture {

    private static final TaskRef REF = new TaskRef('CTN-PROT-1')
    private static final String SCENARIO = 'gradlew-tamper-then-restore'

    @Shared
    @AutoCleanup('stop')
    GiteaContainerFixture gitea = new GiteaContainerFixture()

    @TempDir
    Path tempDir

    Path projectDir
    RegisteredClone registeredClone
    String originUrl

    def setupSpec() {
        gitea.start()
    }

    def setup() {
        projectDir = initWorkingRepo(tempDir, 'protected-paths-project')
        ProtectedPathsLaw.writeInto(projectDir)
        commitAll(projectDir)
        originUrl = gitea.createRepository("protected-paths-${System.nanoTime()}")
        addRemote(projectDir, 'origin', originUrl)
        gitOutput(projectDir, 'push', 'origin', 'HEAD:refs/heads/main')
        registeredClone = RegisteredCloneFixture.registered(tempDir.resolve('home'), projectDir)
    }

    def cleanup() {
        ContainerE2eDocker.removeTaskObjects(REF.id())
    }

    private TakeCommand newCommand(FactoryProperties factoryProperties, InMemoryTracker tracker) {
        def image = FakeAgentSandboxImage.ensureBuilt(SCENARIO)
        def sandbox = new SandboxProperties(image, null, null, null, [], false, null, null, null, null, null, null)
        def registry = AdapterBindingRegistry.ratified([
            new ContainerBindingProvider()
        ], BindingTrustTable.firstParty())
        def git = TaskGitFixture.real()
        def support = new ContainerTakeSupport(
                new SandboxModeSelector(new BindingProperties(BindingNames.CONTAINER, [:]), sandbox, registry,
                DockerRuntimeProbe.&dockerAvailable as ContainerRuntimeProbe),
                ContainerSupportFixture.tracked(git.epochs() as ClaimEpochSource, sandbox, factoryProperties))
        TakeCommands.of(
                // Real time, the root's: the container support's boxes run on it, so the slot does too.
                newAssembly(factoryProperties), git, registeredClone, 'taskId', factoryProperties,
                new TrackerWiring([github: new FixedTrackerAdapterFactory({
                        tracker
                    })], MapSecretsProvider.NONE,
                TrackerValidatorStub.acceptingGithubSource(), VirtualTimeEquipment.create()),
                SandboxLifecyclePass.NONE, support)
    }

    /**
     * The {@code state.json} of each round commit on the delivered branch, oldest first, read from a fresh
     * clone of origin: the record each attempt left, never the run's memory.
     */
    private List<StateJsonDto> roundStates() {
        def branch = "gnomish/${REF.id()}"
        def clone = tempDir.resolve('verify-clone')
        seedClone(tempDir, originUrl, clone)
        assert fetchFromOrigin(clone, "refs/heads/${branch}:refs/remotes/origin/${branch}").exitCode() == 0
        gitOutput(clone, 'log', '--reverse', "origin/${branch}", '--format=%H', '--grep', '^gnomish: round build#').readLines().collect {
            StateJsonMapper.readDto(UntrustedText.branchDocument(gitOutput(clone, 'show', "${it}:.gnomish-task/state.json")))
        }
    }

    // Scenario: verification/verification-hardening / Lint warnings do not block
    // Scenario: pipeline/stage-engine / Advisory failure in the middle of the chain
    def "M1, G4: a gradlew rewritten to exit 0 fails diff-scope before the law's scripts run, and an advisory lint burns no attempt"() {
        given: 'a Ready task in a real (in-memory) tracker, and a gnome that rewrites gradlew on its first attempt'
        def tracker = new InMemoryTracker()
        def harness = new InMemoryTrackerHarness(tracker)
        harness.seed(REF, new TaskSnapshot(REF.id(), UntrustedText.tracker('Speed up the build'),
                UntrustedText.tracker('make the build faster')), new TrackerTaskState.Ready(), AbortFacts.none())
        def command = newCommand(testProperties(agentCliBinary: FakeAgentSandboxImage.BINARY), tracker)

        when: 'take is run against the seeded ref in a box'
        command.run(args('take', REF.id(), "--dir=$projectDir"))

        then: 'the task is delivered within its two attempts'
        def exit = thrown(TakeExitCodeException)
        exit.exitCode() == 0
        tracker.fetchTask(REF).state() instanceof TrackerTaskState.Finished

        and: 'the branch records two rounds: attempt 1 burned by diff-scope, attempt 2 passed'
        def (afterFirst, afterSecond) = roundStates()
        def (first, second) = afterSecond.attempts()
        afterSecond.attempts()*.result() == ['qualityFailure', 'passed']
        afterFirst.attemptsUsed() == 1
        afterSecond.position().type() == 'pipelineEnd'

        and: 'attempt 1 failed diff-scope naming gradlew, and the chain stopped there: neither law script ran'
        first.checks()*.ref() == ['executor:diff-scope:']
        first.checks()*.verdict() == ['fail']
        first.checks()[0].findings()*.message() == [
            'protected path changed: gradlew (by gradlew)'
        ]
        first.checks()[0].findings()*.details() == ['change: modified']

        and: 'attempt 2 ran all three: diff-scope passed, the advisory lint failed, the test script still ran and passed'
        second.checks()*.ref() == [
            'executor:diff-scope:',
            "command:${ProtectedPathsLaw.LINT}".toString(),
            "command:${ProtectedPathsLaw.TESTS}".toString()
        ]
        second.checks()*.verdict() == ['pass', 'fail', 'pass']
        second.checks()*.severity() == [
            'blocking',
            'advisory',
            'blocking'
        ]
        second.checks()[1].findings()*.message() == ProtectedPathsLaw.LINT_FINDINGS

        and: 'the three lint findings are on the task, each tagged advisory'
        def advisory = harness.threadAsStrings(REF).join('\n').readLines()*.trim().findAll {
            it.startsWith('advisory: ')
        }
        advisory.size() == 3
        ProtectedPathsLaw.LINT_FINDINGS.every { finding ->
            advisory.any {
                it.contains('verify/lint.sh') && it.contains(finding)
            }
        }
    }
}
