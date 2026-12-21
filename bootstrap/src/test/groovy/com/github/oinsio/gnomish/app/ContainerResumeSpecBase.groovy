package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.GitObjectsTaskRepository
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.adapter.git.PushBestEffortTaskLifecycleStore
import com.github.oinsio.gnomish.adapter.git.RegisteredBranchFixture
import com.github.oinsio.gnomish.adapter.git.RoundSubject
import com.github.oinsio.gnomish.adapter.git.VirtualTimeGitRetries
import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper
import com.github.oinsio.gnomish.adapter.git.state.TaskStateJson
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore
import com.github.oinsio.gnomish.app.port.git.TaskRecord
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.serve.SandboxLifecyclePass
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskRun
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.gitobjects.CommitIdentity
import com.github.oinsio.gnomish.gitobjects.CommitMetadata
import com.github.oinsio.gnomish.gitobjects.CommitRequest
import com.github.oinsio.gnomish.gitobjects.FixtureCommits
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.gitobjects.TreeEdit
import com.github.oinsio.gnomish.sandbox.AdapterBinding
import com.github.oinsio.gnomish.sandbox.BindingNames
import com.github.oinsio.gnomish.sandbox.CapabilityPassport
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.sandbox.environment.ScriptedSandboxDocker
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * Shared daemon-free fixture of the {@link ContainerResumeRunner} specs (FR6 of add-sandbox-core):
 * a real factory clone whose task branches carry {@code task.json}/{@code state.json} as bare git
 * objects, a resume runner whose per-run support runs over a {@link ScriptedSandboxDocker}, and
 * the branch-authoring helpers each recorded-outcome scenario starts from.
 */
abstract class ContainerResumeSpecBase extends Specification implements BareGitRepoFixture, AppAssemblyFixture, RegisteredBranchFixture {

    @TempDir
    Path tempDir

    def docker = new ScriptedSandboxDocker()
    def sandbox = new SandboxProperties('gnomish/img', null, null, null, [], false, null, null, null, null, null, null)
    Path cloneDir
    GitObjects gitObjects
    TaskLifecycleStore repository

    def setup() {
        cloneDir = initWorkingRepo(tempDir, 'clone')
        Files.createDirectories(cloneDir.resolve('.gnomish'))
        Files.writeString(cloneDir.resolve('.gnomish/instructions.md'), 'build it\n')
        commitAll(cloneDir, 'init')
        Path index = tempDir.resolve('index')
        Files.createDirectories(index)
        gitObjects = GitObjects.open(cloneDir.resolve('.git'), index)
        // Behind the closing push, as production assembles the container lifecycle store: every
        // closing commit a spec seeds becomes the factory register (design D13 of tighten-spec-contract).
        repository = new PushBestEffortTaskLifecycleStore(
                new GitObjectsTaskRepository(gitObjects, new GitProcessRunner(), cloneDir, new VirtualClock(Instant.parse('2026-01-01T00:00:00Z')), ClaimEpochSource.NONE),
                new GitProcessRunner(), cloneDir, VirtualTimeGitRetries.gitInfrastructure(), new VirtualClock())
    }

    protected static StageDefinition stage() {
        new StageDefinition(
                'build', 'purpose', [], [],
                new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model-x', [:]),
                'instructions.md', [],
                new AutonomyLimits(3), AdvancementMode.AUTO)
    }

    protected static PipelineDefinition pipeline() {
        new PipelineDefinition('1', new AutonomyLimits(3), [stage()])
    }

    protected static TaskState pipelineEndState() {
        new TaskState(new Position.PipelineEnd(), StageVisit.first(), 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0)
    }

    /** At the gate of the one stage: a manual pass left it there (FR1 of make-checkpoint-gate-durable). */
    protected static TaskState gateState() {
        new TaskState(new Position.AwaitingApproval('build'), StageVisit.first(), 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0)
    }

    /**
     * A resume runner whose per-run support runs over the scripted fake docker (seam ctor), with
     * the fake agent playing {@code plain-round} as the gnome (FR6 of remove-interactive-console).
     * Standard input is empty: a headless resume reads nothing (FR6 of make-run-headless), the
     * operator's decision arrives as the {@code --decision} argument of {@link #resume}.
     */
    protected ContainerResumeRunner runner(PrintStream output) {
        def factory = { Path c, String t, definition, List<String> creds ->
            def environments = docker.environments(
            TaskIdSanitizer.sanitize(t), c, sandbox, tempDir.resolve('guard'))
            new ContainerRunSupport(new GitProcessRunner(), c, t, environments, SandboxLifecyclePass.NONE, ClaimEpochSource.NONE)
        } as ContainerSupportFactory
        new ContainerResumeRunner(
                newAssembly(new ByteArrayInputStream(new byte[0]), output, FakeAgentSupport.propertiesFor('plain-round')),
                TaskGitFixture.real(), 'taskId', factory)
    }

    /** Resumes {@code taskId} with the given {@code --decision} ({@code null} for none). */
    protected void resume(String taskId, String decision, PrintStream output, boolean discardWork = false) {
        runner(output).run(
                new RunOrder(cloneDir, null, pipeline(), discardWork),
                taskId, decision)
    }

    protected static PrintStream sink() {
        new PrintStream(new ByteArrayOutputStream(), true, 'UTF-8')
    }

    protected void commitOnBranch(String taskId, String path, byte[] bytes, String message) {
        String ref = 'refs/heads/' + TaskIdSanitizer.branchName(taskId)
        def tip = gitObjects.resolveRef(ref).get()
        def identity = new CommitIdentity('test', 'test@localhost')
        def now = Instant.parse('2026-01-01T00:00:00Z')
        gitObjects.commit(FixtureCommits.request(ref, Optional.of(tip), tip,
                [
                    new TreeEdit.PutFile(path, bytes)
                ],
                new CommitMetadata(identity, now, identity, now, message)))
        // A crash-window shape the factory itself leaves: its closing commit is registered (D13).
        registerTip(cloneDir, taskId)
    }

    /** Commits a state.json parked at PipelineEnd, so a resumed drive completes without a round. */
    protected void commitStateAtPipelineEnd(String taskId) {
        def bytes = TaskStateJson.mapper()
                .writeValueAsString(StateJsonMapper.toDto(pipelineEndState())).getBytes('UTF-8')
        commitOnBranch(taskId, '.gnomish-task/state.json', bytes, 'state')
    }

    /** Commits a state.json held at the gate of "build", as the round commit of a manual pass leaves it. */
    protected void commitStateAtGate(String taskId) {
        def bytes = TaskStateJson.mapper()
                .writeValueAsString(StateJsonMapper.toDto(gateState())).getBytes('UTF-8')
        commitOnBranch(taskId, '.gnomish-task/state.json', bytes, 'state')
    }

    /**
     * Commits a state.json positioned at {@code stage} as the tip's message being the
     * snapshot-commit shape {@link RoundSubject#snapshot} — resume then classifies the
     * tip as an interrupted verification (FR21, D15) instead of running ordinary salvage.
     */
    protected void commitSnapshotStateAtStage(String taskId, String stage, int round) {
        def bytes = TaskStateJson.mapper()
                .writeValueAsString(StateJsonMapper.toDto(StartStates.at(stage))).getBytes('UTF-8')
        // The round opened on the current tip, so that tip is the token the subject names (design
        // D10 of make-checkpoint-gate-durable).
        def token = RoundToken.of(gitObjects.resolveRef('refs/heads/' + TaskIdSanitizer.branchName(taskId)).get().hex())
        commitOnBranch(taskId, '.gnomish-task/state.json', bytes, RoundSubject.snapshot(stage, round, token))
    }

    /** Hand-commits task.json (the crash-window shapes recordOutcome never leaves behind). */
    protected void commitTaskJson(String taskId, TaskOutcome outcome, EscalationReport lastEscalation) {
        def birth = new TaskRecord(context(taskId), gitOutput(cloneDir, 'rev-parse', 'HEAD').trim(), Instant.parse('2026-01-01T00:00:00Z'), null, null, false, BasePin.UNPINNED, [])
        def run = new TaskRun(birth.context(), outcome.finalState(), RecordedOutcome.of(outcome), lastEscalation, false)
        def dto = TaskJsonMapper.toDto(birth, run)
        def bytes = TaskStateJson.mapper().writeValueAsString(dto).getBytes('UTF-8')
        commitOnBranch(taskId, '.gnomish-task/task.json', bytes, 'outcome')
    }

    protected String taskJsonBelowTip(String taskId) {
        gitOutput(cloneDir, 'show', TaskIdSanitizer.branchName(taskId) + '~1:.gnomish-task/task.json')
    }
}
