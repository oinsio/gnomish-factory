package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.BestEffortClosingPush
import com.github.oinsio.gnomish.adapter.git.EnvironmentAttemptPersistence
import com.github.oinsio.gnomish.adapter.git.GitObjectsTaskRepository
import com.github.oinsio.gnomish.adapter.git.GitOperatorAdmission
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.adapter.git.LocalBoxEnvironment
import com.github.oinsio.gnomish.adapter.git.PushBestEffortAttemptPersistence
import com.github.oinsio.gnomish.adapter.git.PushBestEffortTaskLifecycleStore
import com.github.oinsio.gnomish.adapter.git.RoundBox
import com.github.oinsio.gnomish.adapter.git.SandboxRoundEnvironmentSource
import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.adapter.git.VirtualTimeGitRetries
import com.github.oinsio.gnomish.adapter.law.PipelineLaw
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.app.port.git.CurrentRound
import com.github.oinsio.gnomish.app.port.git.OperatorAdmission
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.serve.SandboxLifecyclePass
import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.Engine
import com.github.oinsio.gnomish.domain.engine.EnginePorts
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualSleeper
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.port.RoundIdentity
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.gitobjects.CommitIdentity
import com.github.oinsio.gnomish.gitobjects.CommitMetadata
import com.github.oinsio.gnomish.gitobjects.CommitRequest
import com.github.oinsio.gnomish.gitobjects.FixtureCommits
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.gitobjects.TreeEdit
import com.github.oinsio.gnomish.sandbox.AdapterBinding
import com.github.oinsio.gnomish.sandbox.BindingNames
import com.github.oinsio.gnomish.sandbox.CapabilityPassport
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.sandbox.environment.ScriptedSandboxDocker
import com.github.oinsio.gnomish.testfixtures.TestLaws
import com.github.oinsio.gnomish.testfixtures.standin.StandIn
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.Optional
import java.util.function.UnaryOperator

/**
 * The container medium of the identity specs (task 5.3 of make-checkpoint-gate-durable): a factory
 * clone whose task branch is written as bare objects, with a converged bare origin — converged on
 * purpose, the subject is the continuation's write, not base resolution.
 *
 * <p><b>The park.</b> A fresh container run cannot close a round daemon-free — over the scripted
 * docker a round never lands its snapshot ({@code ContainerResumeRunnerSpec}) — so the run is
 * driven one layer down, the way {@code RoundTokenIdentitySpec} drives it: the domain {@link
 * Engine} over the real round adapters (the {@code claude} entry's stage half ({@link ClaudeStageFixture}) with the fake agent, {@link
 * SandboxRoundEnvironmentSource}, {@link EnvironmentAttemptPersistence}) and a {@link
 * LocalBoxEnvironment} for the box. The round commit that leaves the gate or the stop is therefore
 * the production one; the park is recorded through {@link ContainerRunSupport#recordPark}, the
 * terminal boundary's own write, which replicates it to origin.
 *
 * <p><b>The continuation.</b> {@link ContainerResumeRunner} — {@code run --resume} — over a support
 * whose boxes run on the scripted docker ({@code ContainerResumeSpecBase}'s seam): the arm lands
 * its one commit through the support's push-decorated repository before any round, and the round
 * after it aborts there, which the specs do not judge.
 *
 * <p>Claimless on purpose: {@code gnomish run} claims nothing, so neither the writers nor the
 * support hold a tenure ({@code ClaimlessGitBoundarySpec}, the plain-{@code run} reason).
 */
class ContainerContinuationMedium implements ContinuationMedium, BareGitRepoFixture, AppAssemblyFixture {

    private static final PipelineLaw LAW = PipelineLaw.ofContent(['instructions.md': 'build it\n'])

    private final Path root
    private final Path cloneDir
    private final Path origin
    private final GitProcessRunner runner = new GitProcessRunner()
    private final ScriptedSandboxDocker docker = new ScriptedSandboxDocker()
    private final SandboxProperties sandbox = new SandboxProperties('gnomish/img', null, null, null, [], false, null, null, null, null, null, null)

    ContainerContinuationMedium(Path root) {
        this.root = Files.createDirectories(root)
        cloneDir = initWorkingRepo(root, 'clone')
        Files.createDirectories(cloneDir.resolve('.gnomish'))
        Files.writeString(cloneDir.resolve('.gnomish/instructions.md'), 'build it\n')
        commitAll(cloneDir, 'init')
        origin = addConvergedOrigin(cloneDir, root)
    }

    @Override
    String name() {
        'container'
    }

    @Override
    Path origin() {
        origin
    }

    @Override
    void park(String taskId, PipelineDefinition definition, String scenario) {
        support(cloneDir, taskId).recordPark(drivenToPark(taskId, definition, scenario), TrackerWrite.NONE)
    }

    @Override
    void parkKilled(String taskId, PipelineDefinition definition, String scenario) {
        drivenToPark(taskId, definition, scenario)
    }

    /** The run up to its park, which the caller records or, dead by then, does not. */
    private TaskOutcome drivenToPark(String taskId, PipelineDefinition definition, String scenario) {
        def first = TaskState.atStart(definition)
        record(taskId, first)
        def outcome = drive(taskId, definition, FakeAgentSupport.propertiesFor(scenario), context(taskId), first)
        assert outcome instanceof TaskOutcome.Paused || outcome instanceof TaskOutcome.Escalated: "the run of ${taskId} did not park: ${outcome}"
        outcome
    }

    @Override
    void record(String taskId, TaskState state) {
        new PushBestEffortTaskLifecycleStore(
                new GitObjectsTaskRepository(objects(), new GitProcessRunner(), cloneDir, new VirtualClock(Instant.parse('2026-01-01T00:00:00Z')), ClaimEpochSource.NONE),
                runner, cloneDir, VirtualTimeGitRetries.gitInfrastructure(), new VirtualClock()).createTask(context(taskId),
                TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), state)
    }

    /** The scripted box runs no program, so the answer is what its describe's result file reads as. */
    @Override
    Path describing(String answer) {
        docker.boxFile = { String path ->
            path.contains('describe') ? StandIn.data("executor-describe#${answer}") : null
        }
        Path.of('/opt/acme')
    }

    /**
     * One drive of the engine from {@code first}, in a fresh local box over the clone's tip, with
     * {@code agent} playing the rounds — the park's own drive, and a second instance's next round
     * after an answer, started from the record (NFR-R2 of extract-agent-round-runner).
     */
    TaskOutcome drive(String taskId, PipelineDefinition definition, FactoryProperties agent, TaskContext context, TaskState first) {
        def objects = objects()
        def rounds = new CurrentRound()
        def box = new LocalBoxEnvironment(cloneDir, Files.createTempDirectory(root, 'box'))
        def roundBox = new RoundBox({ RoundToken served ->
            box
        }, runner, cloneDir, taskId, rounds)
        def source = new SandboxRoundEnvironmentSource(roundBox, TestLaws.empty(), runner, cloneDir, taskId, rounds, new VirtualClock())
        // Ahead of the fixed instant the local box stamps process starts with, so wall time is positive.
        def executor = ClaudeStageFixture.executor(agent, new VirtualClock(LocalBoxEnvironment.EXEC_STAMP.plusSeconds(3600)), ChildEnvAllowlist.none(), LAW, source)
        // Behind the closing push, as ContainerRunSupport#persistence assembles it (design D13).
        def persistence = new PushBestEffortAttemptPersistence(
                new EnvironmentAttemptPersistence({
                    -> Optional.of(box)
                }, runner, cloneDir, objects, rounds, ClaimEpochSource.NONE, new VirtualClock()),
                new BestEffortClosingPush(runner), cloneDir)
        def clock = new VirtualClock()
        // The engine's check rounds through the run's check dispatch, as the run assembly routes them
        // (task 4.2f of migrate-verify-to-executor-contract).
        def ports = new EnginePorts(HandAssembledCheckDispatch.routed(executor, definition, cloneDir), new RecordingEventListener(), persistence,
                VirtualTimeEquipment.on(clock), source.identity())
        new Engine().run(definition, context, first, new DirectoryWorkspace(Files.createTempDirectory(root, 'workspace')), ports)
    }

    @Override
    void plantStaleRequest(String taskId) {
        String ref = 'refs/heads/' + TaskIdSanitizer.branchName(taskId)
        def objects = objects()
        def tip = objects.resolveRef(ref).get()
        def identity = new CommitIdentity('gnome', 'gnome@sandbox.local')
        def now = Instant.parse('2026-01-01T00:00:00Z')
        objects.commit(FixtureCommits.request(ref, Optional.of(tip), tip,
                [
                    new TreeEdit.PutFile(BranchHistory.STALE_REQUEST, '{"question":"left over?","options":[]}'.getBytes('UTF-8'))
                ],
                new CommitMetadata(identity, now, identity, now, 'a request left on the tip')))
        gitOutput(cloneDir, 'push', 'origin', "${ref}:${ref}")
        // A commit above a parked register is a foreign range (D28 of harden-verification-
        // integrity): the operator's admission (D27) closes it and pushes the pair.
        assert new GitOperatorAdmission(new GitProcessRunner(), new VirtualClock()).admit(cloneDir, taskId)
        instanceof OperatorAdmission.Admitted
    }

    @Override
    ResumeEnd resume(String taskId, PipelineDefinition definition, String scenario, String decision) {
        resume(taskId, definition, scenario, decision, UnaryOperator.identity())
    }

    @Override
    void resumeKilledAt(ResumeKill kill, String taskId, PipelineDefinition definition, String scenario, String decision) {
        resume(taskId, definition, scenario, decision, { ContainerSupportFactory it ->
            kill.container(it)
        } as UnaryOperator<ContainerSupportFactory>)
    }

    /** {@link #resume} over the supports {@code supports} makes of the real ones, for a resume that is killed. */
    ResumeEnd resume(String taskId, PipelineDefinition definition, String scenario, String decision,
            UnaryOperator<ContainerSupportFactory> supports) {
        def factory = { Path c, String t, d, List<String> creds ->
            support(c, t)
        } as ContainerSupportFactory
        def out = new ByteArrayOutputStream()
        RuntimeException stop = null
        def assembly = newAssembly(new ByteArrayInputStream(new byte[0]),
                new PrintStream(out, true, 'UTF-8'), FakeAgentSupport.propertiesFor(scenario))
        try {
            new ContainerResumeRunner(assembly, TaskGitFixture.real(), 'taskId', supports.apply(factory))
                    .run(new RunOrder(cloneDir, null, definition, false), taskId, decision)
        } catch (AbortedException | RunParkedException ended) {
            // The drive after the continuation ended (a scripted box never closes a round); the
            // continuation commit is already on origin.
            stop = ended
        }
        new ResumeEnd(stop, out.toString('UTF-8'))
    }

    private ContainerRunSupport support(Path clone, String taskId) {
        def environments = docker.environments(TaskIdSanitizer.sanitize(taskId), clone, sandbox, root.resolve('guard'))
        new ContainerRunSupport(runner, clone, taskId, environments, SandboxLifecyclePass.NONE, ClaimEpochSource.NONE)
    }

    private GitObjects objects() {
        GitObjects.open(cloneDir.resolve('.git'), Files.createTempDirectory(root, 'index'))
    }
}
