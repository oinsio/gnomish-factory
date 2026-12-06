package com.github.oinsio.gnomish.app

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.adapter.git.OriginRemote
import com.github.oinsio.gnomish.adapter.pipeline.TrackerValidatorStub
import com.github.oinsio.gnomish.adapter.tracker.FixedTrackerAdapterFactory
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTrackerHarness
import com.github.oinsio.gnomish.app.git.ProjectIdentity
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.app.port.run.ContainerRuntimeProbe
import com.github.oinsio.gnomish.app.port.secrets.fake.MapSecretsProvider
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.ClaimResult
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.app.serve.SandboxLifecyclePass
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.sandbox.AdapterBindingRegistry
import com.github.oinsio.gnomish.sandbox.BindingNames
import com.github.oinsio.gnomish.sandbox.BindingProperties
import com.github.oinsio.gnomish.sandbox.BindingTrustTable
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.sandbox.environment.ContainerBindingProvider
import com.github.oinsio.gnomish.sandbox.environment.DockerRuntimeProbe
import com.github.oinsio.gnomish.sandbox.environment.GuardImageAvailability
import com.github.oinsio.gnomish.testfixtures.TestLaws
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import spock.lang.IgnoreIf
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

/**
 * FR11, design D14 as amended and D18 of harden-verification-integrity — the identity spec of the
 * ownership stamp, on a real daemon: a container-mode {@code take} assembled as the composition root
 * assembles it (one {@link ProjectScope} for the claim and the boxes, the run's tenure book for the
 * epoch) claims a task, creates its round box, and parks it on an escalation, so the box is kept.
 * The labels of the box's four objects — container, guard, volume, network — are read back from the
 * runtime and equal the stamp the owner holds: the instance the claim was issued under, the epoch
 * the claim was acquired with, each object's role, the round token the box was created for (the
 * descriptive served label, task 4.1 of harden-verification-integrity), and nothing else — no path,
 * host name or credential. A verification box and a verdict request's box, created by the run's one
 * check source at the attempt commit, carry that commit as their served label (task 4.2).
 *
 * <p>Docker- and guard-image-gated: skips cleanly with no daemon or no pullable mitmproxy image.
 */
@Timeout(value = 420, unit = TimeUnit.SECONDS)
@IgnoreIf(
value = {
    !GuardImageAvailability.available()
},
reason = 'Docker daemon or guard image unavailable — Docker is a dev/CI prerequisite for the container E2E layer')
class LabelStampIdentitySpec extends Specification implements BareGitRepoFixture, AppAssemblyFixture, ApplicationArgumentsFixture {

    private static final TaskRef REF = new TaskRef('CTN-STAMP-1')
    private static final String KEY = TaskIdSanitizer.sanitize(REF.id())
    private static final String LABEL = 'com.github.oinsio.gnomish.'

    @TempDir
    Path tempDir

    Path projectDir
    List<String> claimIds = Collections.synchronizedList([])
    List<Long> claimEpochs = Collections.synchronizedList([])
    InMemoryTracker tracker = new InMemoryTracker() {
        @Override
        ClaimResult claim(TaskRef ref, String instanceId) {
            def result = super.claim(ref, instanceId)
            claimIds << instanceId
            if (result instanceof ClaimResult.Acquired) {
                claimEpochs << ((ClaimResult.Acquired) result).epoch().token()
            }
            result
        }
    }

    def setup() {
        projectDir = initWorkingRepo(tempDir, 'stamp-project')
        StampTakeProject.write(projectDir)
        commitAll(projectDir)
        addOrigin(projectDir, tempDir)
        new InMemoryTrackerHarness(tracker).seed(REF, new TaskSnapshot(REF.id(), UntrustedText.tracker('Stamp it'),
                UntrustedText.tracker('please stamp')), new TrackerTaskState.Ready(), AbortFacts.none())
    }

    def cleanup() {
        ContainerE2eDocker.removeTaskObjects(KEY)
    }

    // Scenario: sandbox/sandbox-lifecycle / The stamped instance is the one the claim was issued under
    def "FR11: the labels of the four objects of a box equal the stamp its owner holds, under the claim's instance and epoch, serving its round's token"() {
        given: 'one project scope for the claim and the boxes, as the root wires its one bean'
        def clone = RegisteredCloneFixture.registered(tempDir.resolve('home'), projectDir)
        def scope = RegisteredCloneFixture.scope(clone)
        def image = FakeAgentSandboxImage.ensureBuilt('decision-needed')
        def sandbox = new SandboxProperties(image, null, null, null, [], false, null, null, null, null, null, null)
        def factoryProperties = testProperties(agentCliBinary: FakeAgentSandboxImage.BINARY)
        def git = TaskGitFixture.real()
        def containers = new ContainerTakeSupport(
                new SandboxModeSelector(new BindingProperties(BindingNames.CONTAINER, [:]), sandbox,
                AdapterBindingRegistry.ratified([
                    new ContainerBindingProvider()
                ], BindingTrustTable.firstParty()),
                DockerRuntimeProbe.&dockerAvailable as ContainerRuntimeProbe),
                ContainerSupportFixture.tracked(git.epochs(), sandbox, factoryProperties, scope))
        def command = TakeCommands.of(newAssembly(factoryProperties), git, scope, 'taskId', factoryProperties,
                new TrackerWiring([github: new FixedTrackerAdapterFactory({
                        tracker
                    })], MapSecretsProvider.NONE,
                TrackerValidatorStub.acceptingGithubSource(), VirtualTimeEquipment.create()),
                SandboxLifecyclePass.NONE, containers)

        when: 'the take claims the task and parks it on the agent\'s question, keeping the box'
        command.run(args('take', REF.id(), "--dir=$projectDir"))

        then:
        thrown(TakeExitCodeException)
        claimIds.size() == 1
        claimEpochs.size() == 1

        and: 'the box\'s four objects exist, each under its own minted name'
        def objects = ['box', 'guard', 'vol', 'net'].collectEntries {
            [(it): ContainerE2eDocker.named(it, KEY)]
        }
        objects.values().every {
            ContainerE2eDocker.taskObjects(KEY).contains(it)
        }

        and: 'the round the box was created for: the token its attempt record holds'
        def state = new ObjectMapper().readTree(
                gitOutput(projectDir, 'show', 'refs/heads/' + TaskIdSanitizer.branchName(REF.id()) + ':.gnomish-task/state.json'))
        def attempts = state.get('attempts')
        def roundToken = attempts.get(attempts.size() - 1).get('roundToken').asText()
        roundToken ==~ /[0-9a-f]{40}/

        and: 'every one carries exactly the stamp: the claim\'s instance and epoch, its role, the round it serves, nothing else'
        def projectId = ProjectIdentity.resolve(null, new OriginRemote(new GitProcessRunner()).url(projectDir), projectDir)
        def stamp = { String role ->
            [
                (LABEL + 'factory') : 'true',
                (LABEL + 'task') : KEY,
                (LABEL + 'mode') : 'tracked',
                (LABEL + 'project') : projectId,
                (LABEL + 'role') : role,
                (LABEL + 'instance'): claimIds[0],
                (LABEL + 'epoch') : claimEpochs[0].toString(),
                (LABEL + 'serves') : roundToken
            ]
        }
        ContainerE2eDocker.factoryLabelsOf(objects.box) == stamp('main')
        ContainerE2eDocker.factoryLabelsOf(objects.vol) == stamp('main')
        ContainerE2eDocker.factoryLabelsOf(objects.net) == stamp('main')
        ContainerE2eDocker.factoryLabelsOf(objects.guard) == stamp('guard')

        and: 'the instance is the process\'s one id, the one its scope answers'
        claimIds[0] == scope.instanceId().value()

        and: 'no label value is a path, a host name or a credential'
        def values = objects.values().collectMany {
            ContainerE2eDocker.factoryLabelsOf(it).values()
        }
        values.every { !it.contains('/') && !it.contains(tempDir.toString()) }
        !values.contains(InetAddress.localHost.hostName)
    }

    // FR11, D14 as amended (task 4.2): the boxes the run's one check source creates at the attempt
    //     commit — the verification box, a program request's box and a judge request's box — serve
    //     that commit, the judge's under the judge role.
    def "FR11: the objects of a verification box and of a verdict request's box serve the attempt commit they were created at"() {
        given: 'a run\'s production check source over a real task, and its attempt commit'
        def world = new VerificationBoxWorld(tempDir.resolve('checks'), 'SERVED')
        def boxes = world.support.pieces(null, TestLaws.empty()).freshBoxes()

        when: 'a command check ran, its verification box held until the chain ends; then each request\'s box is held'
        ShellCheckRounds.run(world.runner, VerifyChecks.command('true'), world.attempt())
        def verification = world.verificationLabels()
        world.checks.chainEnded(new AttemptKey(world.taskId, 'work', 0))
        def request = boxes.freshBox(world.tip(), [])
        def requested = world.verificationLabels()
        request.close()
        def judgeRequest = boxes.judgeBox(world.tip(), [])
        def judged = world.judgeLabels()
        judgeRequest.close()

        then: 'every object of all three, distinct boxes, carries the attempt commit under its own role'
        [
            verification,
            requested,
            judged
        ]*.box*.name.toSet().size() == 3
        [
            [verification, 'verification'],
            [requested, 'verification'],
            [judged, 'judge']
        ].every { Map<String, Map<String, String>> objects, String role ->
            objects.values()*.get(LABEL + 'serves').toSet() == [world.tip()] as Set &&
            objects.collect {
                it.value[LABEL + 'role']
            } == [role, 'guard', role, role] &&
            objects.values()*.get(LABEL + 'mode').toSet() == ['manual'] as Set &&
            objects.values()*.get(LABEL + 'instance').toSet().size() == 1
        }

        cleanup:
        world?.cleanup()
    }
}
