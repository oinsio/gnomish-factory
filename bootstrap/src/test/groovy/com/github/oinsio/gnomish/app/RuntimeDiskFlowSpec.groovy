package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTrackerHarness
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.app.lease.ClaimBeat
import com.github.oinsio.gnomish.app.lease.ClaimLossFlag
import com.github.oinsio.gnomish.app.port.run.ContainerRuntimeProbe
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.InstanceId
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.app.serve.SandboxLifecyclePass
import com.github.oinsio.gnomish.app.take.AbortFuse
import com.github.oinsio.gnomish.app.take.AbortHandler
import com.github.oinsio.gnomish.app.take.DaemonConditionKind
import com.github.oinsio.gnomish.app.take.TakeExitCodeMapper
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.baseref.BaseDefinition
import com.github.oinsio.gnomish.baseref.DefaultBranch
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskRefusedException
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.sandbox.AdapterBindingRegistry
import com.github.oinsio.gnomish.sandbox.BindingNames
import com.github.oinsio.gnomish.sandbox.BindingProperties
import com.github.oinsio.gnomish.sandbox.BindingTrustTable
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.sandbox.environment.ContainerBindingProvider
import com.github.oinsio.gnomish.sandbox.environment.RecordingDockerCli
import com.github.oinsio.gnomish.sandbox.environment.ScriptedSandboxDocker
import com.github.oinsio.gnomish.status.PickupHolder
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR14, UX3 of harden-verification-integrity (design D17 as amended 2026-12-02): the runtime-disk
 * refusal ends a {@code take} and a {@code run} as the other operator preconditions do, met at the
 * first box before the engine. Driven over the real container support and a scripted docker whose
 * free-space probe reports a full runtime. The mid-run case — the refusal met at a check's box
 * inside the engine — is pinned where the engine's catch-alls live ({@code
 * RuntimeDiskRefusalPassThroughSpec}).
 */
class RuntimeDiskFlowSpec extends Specification implements BareGitRepoFixture, AppAssemblyFixture, ServeObservabilityFixture {

    private static final TaskRef REF = new TaskRef('PROJ-1')
    private static final InstanceId INSTANCE = new InstanceId('gnomish-factory', 'rd0001')
    /** 100 GiB with 5 GiB free: under the default 10 % of bytes. */
    private static final String FULL = RecordingDockerCli.dfReport(100L * 1024 * 1024, 5L * 1024 * 1024, 1_000_000, 500_000)

    @TempDir
    Path tempDir

    def git = TaskGitFixture.real()
    def docker = new ScriptedSandboxDocker()
    def sandbox = new SandboxProperties('gnomish/img', null, null, null, [], false, null, null, null, null, null, null)
    def tracker = new InMemoryTracker()
    Path cloneDir

    def setup() {
        cloneDir = initWorkingRepo(tempDir, 'clone')
        writeMinimalProject(cloneDir)
        commitAll(cloneDir, 'init')
        addConvergedOrigin(cloneDir, tempDir)
        new InMemoryTrackerHarness(tracker).seed(REF,
                new TaskSnapshot(REF.id(), UntrustedText.tracker('title'), UntrustedText.tracker('body')),
                new TrackerTaskState.Ready(), AbortFacts.none())
    }

    // Scenario: serve/factory-serve / take and run report the condition as the other preconditions
    def "UX3: take ends on the runtime-disk precondition with its operator line on exit 8, and run exits 8 with it"() {
        given:
        docker.diskReport = { -> FULL }

        when: 'a fresh take meets the full runtime at its first box'
        def result = take(pipeline([]))

        then: 'the typed result, its operator line naming the command, on the shared code 8, released plain'
        result instanceof TakeResult.OperatorPreconditionUnmet
        ((TakeResult.OperatorPreconditionUnmet) result).kind() == DaemonConditionKind.RUNTIME_DISK
        ((TakeResult.OperatorPreconditionUnmet) result).reason().forLog().contains('`docker system df`')
        TakeExitCodeMapper.exitCodeFor(result) == 8
        tracker.fetchTask(REF).abortFacts().count() == 0

        when: 'a fresh run meets it too'
        new ContainerGitModeRunner(
                newAssembly(new ByteArrayInputStream(new byte[0]), sink(), FakeAgentSupport.propertiesFor('plain-round')),
                git, factory(), LiveConsoleIO.onStdout())
                .run(new RunOrder(cloneDir, null, pipeline([]), false), context('T-FRESH'), TaskState.atStageStart('build'))

        then: 'the refusal itself, on the code of an unmet operator precondition'
        def refused = thrown(RuntimeDiskRefusedException)
        new RunExitCodeMapper().getExitCode(refused) == 8
        refused.message.contains('`docker system df`')

        and: 'no round ran in either'
        !docker.starts.any { it.contains('stream-json') }
    }

    private TakeResult take(PipelineDefinition pipeline) {
        new TakeClaimAndWorkFactory(wiring()).forSlot().claimAndWork(
                new TakeOrder(new RunOrder(cloneDir, null, pipeline, false), tracker.fetchTask(REF), tracker, INSTANCE))
    }

    private ContainerSupportFactory factory() {
        { Path c, String t, d, List<String> creds ->
            new ContainerRunSupport(new GitProcessRunner(), c, t,
            docker.environments(TaskIdSanitizer.sanitize(t), c, sandbox, tempDir.resolve('guard')),
            SandboxLifecyclePass.NONE, git.epochs())
        } as ContainerSupportFactory
    }

    private SlotWiring wiring() {
        def selector = new SandboxModeSelector(new BindingProperties(BindingNames.CONTAINER, [:]), sandbox,
        AdapterBindingRegistry.ratified([
            new ContainerBindingProvider()
        ], BindingTrustTable.firstParty()),
        { true } as ContainerRuntimeProbe)
        def assembly = newAssembly(new ByteArrayInputStream(new byte[0]), sink(),
                FakeAgentSupport.propertiesFor('plain-round'))
        new SlotWiring(assembly, git, RegisteredCloneFixture.registered(tempDir.resolve('home'), cloneDir),
                'taskId', new AbortFuse(new AbortHandler(tracker, assembly.timeEquipment().clock()), 3), [],
                new ContainerTakeSupport(selector, factory()), new ClaimTenure(ClaimBeat.NONE, new ClaimLossFlag()),
                new TrustedBaseContext(BaseDefinition.none(), new DefaultBranch(currentBranch(cloneDir))), ProviderHoldFixture.recorder(tracker, assembly.timeEquipment().clock()), new PickupHolder())
    }

    private static PipelineDefinition pipeline(List verify) {
        new PipelineDefinition('1', new AutonomyLimits(3), [
            new StageDefinition('build', 'purpose', [], [],
            new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model-x', [:]),
            'stages/build/instructions.md', verify, new AutonomyLimits(3), AdvancementMode.AUTO)
        ])
    }

    private static PrintStream sink() {
        new PrintStream(new ByteArrayOutputStream(), true, 'UTF-8')
    }
}
