package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTrackerHarness
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.app.lease.ClaimBeat
import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.lease.ClaimLossFlag
import com.github.oinsio.gnomish.app.lease.EpochRecordingTracker
import com.github.oinsio.gnomish.app.port.git.TaskGit
import com.github.oinsio.gnomish.app.port.run.ContainerRuntimeProbe
import com.github.oinsio.gnomish.app.port.run.SandboxRunSupport
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.InstanceId
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.app.serve.SandboxLifecyclePass
import com.github.oinsio.gnomish.app.take.AbortFuse
import com.github.oinsio.gnomish.app.take.AbortHandler
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.baseref.BaseDefinition
import com.github.oinsio.gnomish.baseref.DefaultBranch
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.sandbox.AdapterBindingRegistry
import com.github.oinsio.gnomish.sandbox.BindingNames
import com.github.oinsio.gnomish.sandbox.BindingProperties
import com.github.oinsio.gnomish.sandbox.BindingTrustTable
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.sandbox.environment.ContainerBindingProvider
import com.github.oinsio.gnomish.sandbox.environment.FactoryDockerLabels
import com.github.oinsio.gnomish.sandbox.environment.OwnershipMode
import com.github.oinsio.gnomish.sandbox.environment.RunOwnership
import com.github.oinsio.gnomish.sandbox.environment.ScriptedDockerObjects
import com.github.oinsio.gnomish.sandbox.environment.ScriptedSandboxDocker
import com.github.oinsio.gnomish.status.PickupHolder
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path

/**
 * The world of {@code UnsettledRunExitSpec}: a claimed container {@code take} over the production
 * claim chain ({@link TakeClaimAndWorkFactory}), the production container support over a scripted
 * daemon, every box {@code tracked} and stamped from the bundle's one tenure book — the book the
 * claim fills through the production {@link EpochRecordingTracker} and the tenure's end empties
 * (design D15 as amended 2026-11-30 of harden-verification-integrity; ADR 0021 decision 7).
 *
 * <p>A row injects its exit at the production call the review named, through a seam the bundle
 * already has: a wrapped run support ({@link #supportFault}), a wrapped branch capability
 * ({@link TaskGit#withBranches}), the claim-loss flag, the scripted daemon's answers. Nothing here
 * settles a box: whatever the run left is what a pass after the tenure would list.
 */
final class UnsettledExitWorld {

    static final TaskRef REF = new TaskRef('PROJ-7')
    static final String KEY = TaskIdSanitizer.sanitize(REF.id())
    static final InstanceId INSTANCE = new InstanceId('gnomish-factory', 'ux0001')

    final TaskGit git
    final ScriptedSandboxDocker docker = new ScriptedSandboxDocker()
    final SandboxProperties sandbox = new SandboxProperties('gnomish/img', null, null, null, [], false, null, null, null, null, null, null)
    final InMemoryTracker inMemory = new InMemoryTracker()
    final Tracker tracker
    final ClaimLossFlag lossFlag = new ClaimLossFlag()
    final Path cloneDir
    final Path scratch
    final RunAssembly assembly
    final String baseBranch

    /** Wraps the production support of the run: the identity, or a row's fault at one call. */
    Closure<SandboxRunSupport> supportFault = { SandboxRunSupport real -> real }

    /** The run's task-git bundle: the real one, or a row's copy with one capability replaced. */
    Closure<TaskGit> gitFault = { TaskGit real -> real }

    /**
     * A first take that leaves the branch a resume starts from — its faults set by this closure, its
     * task returned to ready after it — run before the row's own take; or none.
     */
    Closure<?> prior = null

    UnsettledExitWorld(TaskGit git, RunAssembly assembly, Path cloneDir, String baseBranch, Path scratch) {
        this.git = git
        this.assembly = assembly
        this.cloneDir = cloneDir
        this.baseBranch = baseBranch
        this.scratch = scratch
        this.tracker = new EpochRecordingTracker(inMemory, git.epochs())
        new InMemoryTrackerHarness(inMemory).seed(REF,
                new TaskSnapshot(REF.id(), UntrustedText.tracker('title'), UntrustedText.tracker('body')),
                new TrackerTaskState.Ready(), AbortFacts.none())
    }

    /** One claimed take of the task through the production claim chain; its result, or its throw. */
    Object take(PipelineDefinition pipeline) {
        if (prior != null) {
            def rowGit = gitFault
            gitFault = { TaskGit real -> real }
            prior()
            once(pipeline)
            gitFault = rowGit
            supportFault = { SandboxRunSupport real -> real }
            new InMemoryTrackerHarness(inMemory).returnToReady(REF)
        }
        once(pipeline)
    }

    private Object once(PipelineDefinition pipeline) {
        try {
            new TakeClaimAndWorkFactory(wiring()).forSlot().claimAndWork(
                    new TakeOrder(new RunOrder(cloneDir, null, pipeline, false), tracker.fetchTask(REF), tracker, INSTANCE))
        } catch (RuntimeException escaped) {
            escaped
        }
    }

    /** The objects of the task's boxes the scripted daemon holds now, with the labels they carry. */
    Map<String, Map<String, String>> objects() {
        [KEY, KEY + '-j', KEY + '-v'].collectEntries {
            docker.objects.stampsOf(it)
        }
    }

    /** The listed objects no live tenure of the run's book holds: by base task key and epoch label, never a name. */
    Set<String> unheld(Map<String, Map<String, String>> listed) {
        unheldBy(listed, git.epochs())
    }

    /** The same question asked of the book a restarted process holds: empty, as after a kill. */
    Set<String> unheldAfterKill(Map<String, Map<String, String>> listed) {
        unheldBy(listed, new ClaimEpochBook())
    }

    private static Set<String> unheldBy(Map<String, Map<String, String>> listed, ClaimEpochBook book) {
        def tenures = book.liveTenures()
        listed.findAll { name, labels ->
            !tenures.holds(ScriptedDockerObjects.taskKeyOf(labels), new ClaimEpoch(labels[FactoryDockerLabels.EPOCH_LABEL] as long))
        }.keySet()
    }

    private Object registeredClone

    /** The clone registered once for the world: a second take runs over the same registration. */
    private Object registered() {
        registeredClone = registeredClone ?: RegisteredCloneFixture.registered(scratch.resolve('home'), cloneDir)
    }

    private SlotWiring wiring() {
        def factory = { Path c, String t, d, List<String> creds ->
            def ownership = RunOwnership.of(OwnershipMode.TRACKED, ScriptedSandboxDocker.PROJECT, INSTANCE, t, git.epochs())
            supportFault(new ContainerRunSupport(new GitProcessRunner(), c, t,
                    docker.environments(TaskIdSanitizer.sanitize(t), c, sandbox, scratch.resolve('guard'), ownership),
                    SandboxLifecyclePass.NONE, git.epochs()))
        } as ContainerSupportFactory
        def selector = new SandboxModeSelector(new BindingProperties(BindingNames.CONTAINER, [:]), sandbox,
        AdapterBindingRegistry.ratified([
            new ContainerBindingProvider()
        ], BindingTrustTable.firstParty()),
        { true } as ContainerRuntimeProbe)
        new SlotWiring(assembly, gitFault(git), registered(),
                'taskId', new AbortFuse(new AbortHandler(tracker, assembly.timeEquipment().clock()), 3), [],
                new ContainerTakeSupport(selector, factory), new ClaimTenure(ClaimBeat.NONE, lossFlag),
                new TrustedBaseContext(BaseDefinition.none(), new DefaultBranch(baseBranch)), ProviderHoldFixture.recorder(tracker, assembly.timeEquipment().clock()), new PickupHolder())
    }
}
