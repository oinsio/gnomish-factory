package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.check.http.HttpRunContext
import com.github.oinsio.gnomish.adapter.git.*
import com.github.oinsio.gnomish.adapter.git.RoundBox
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper
import com.github.oinsio.gnomish.app.PendingRoundKills.Kill
import com.github.oinsio.gnomish.app.git.TaskWorktreePath
import com.github.oinsio.gnomish.app.port.git.CurrentRound
import com.github.oinsio.gnomish.app.port.git.PendingVerification
import com.github.oinsio.gnomish.app.port.git.RunRound
import com.github.oinsio.gnomish.app.port.git.TaskGit
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore
import com.github.oinsio.gnomish.app.port.run.SandboxRunPieces
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.app.take.AdvisoryNote
import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace
import com.github.oinsio.gnomish.app.workspace.RecordedAttemptCommitWorkspace
import com.github.oinsio.gnomish.domain.engine.*
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.port.AttemptDelivery
import com.github.oinsio.gnomish.domain.engine.port.AttemptPersistence
import com.github.oinsio.gnomish.domain.engine.port.RoundGate
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskProbe
import com.github.oinsio.gnomish.domain.engine.port.VerifyChainEnd
import com.github.oinsio.gnomish.domain.engine.port.Workspace
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.sandbox.*
import com.github.oinsio.gnomish.testfixtures.TestLaws
import com.github.oinsio.gnomish.testfixtures.standin.StandIn
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path

/**
 * The fixture of the specs in which a pending {@code transform} round outlives the instance that ran it
 * (FR11, NFR-R3, NFR-R4, NFR-C2 of extract-agent-round-runner; design D11 as amended 2026-11-25, its
 * kill windows K1–K5; crash-consistency items 8, 10, 14): an instance runs the engine from the state at
 * the register, through the production owners {@link PendingRoundFlowSpecBase} names, over a real bare
 * origin, and dies where its {@link Kill} says; a second instance reads the register through the
 * production recogniser ({@link #recognise}), restores the round cell at its assembly and runs on. The
 * kills are {@link PendingRoundKills}'.
 */
abstract class PendingRoundResumeSpecBase extends PendingRoundFlowSpecBase {

    final TaskGit git = TaskGitFixture.real(runner)

    /** The clone as a run on a task branch registers it: its worktree folder holds the host's working copy. */
    private RegisteredClone registered

    /**
     * The registered clone over {@link #clone}, made on first use (D23 of model-task-run-aggregate):
     * the host's lifecycle store writes in the task's worktree under its folder, as a run's does.
     */
    protected RegisteredClone registered() {
        if (registered == null) {
            registered = RegisteredCloneFixture.registered(tempDir.resolve('home'), clone)
        }
        registered
    }

    /** The host's working copy: the task's worktree at its deterministic path in the registered clone. */
    protected Path hostWorkingCopy() {
        TaskWorktreePath.resolve(registered(), TASK)
    }

    /** {@link #hostWorkingCopy}, checked out on the task branch when no run made it yet. */
    private Path hostWorktree() {
        def workingCopy = hostWorkingCopy()
        if (!Files.exists(workingCopy)) {
            Files.createDirectories(workingCopy.parent)
            gitOutput(clone, 'worktree', 'add', workingCopy.toString(), BRANCH)
        }
        workingCopy
    }

    /** One lifecycle event landed between two instances, by the lifecycle writer of {@code mode} behind its closing push. */
    protected RunChange landed(String mode, RunCommand command) {
        if (mode == 'host') {
            hostWorktree()
            return git.store().taskRepository(registered()).apply(TASK, command)
        }
        boxRepository(runner).apply(TASK, command)
    }

    /** The object medium's repository behind the closing push, as {@code ContainerRunSupport} attaches it. */
    private TaskLifecycleStore boxRepository(GitProcessRunner git) {
        new PushBestEffortTaskLifecycleStore(
                new GitObjectsTaskRepository(objects(), git, clone, new VirtualClock(), this.git.epochs()),
                git, clone, VirtualTimeGitRetries.gitInfrastructure(), new VirtualClock())
    }

    /** What a second instance's pickup reads at the register: on the host after its leftovers are handled. */
    protected PendingVerification recognise(String mode) {
        mode == 'host'
                ? NoSalvageOverVerification.onHost(git.worktrees(), hostWorkingCopy(), TASK, false)
                : new SnapshotTipCheck(runner, clone).inspect(TASK).orElse(null)
    }

    /** One instance in {@code mode}; a box instance runs in a box of its own named {@code box}. */
    protected TaskOutcome instance(String mode, RecordingEventListener listener, PendingVerification pending,
            String box, Kill kill = new Kill()) {
        mode == 'host' ? hostRun(listener, pending, kill) : boxRun(listener, pending, box, kill)
    }

    /** One instance's host run as a git-mode {@code run} assembles it, over the task's one worktree. */
    private TaskOutcome hostRun(RecordingEventListener listener, PendingVerification pending, Kill kill) {
        def workingCopy = hostWorktree()
        def taskGit = kill.git == null ? git : TaskGitFixture.real(kill.git)
        def run = RunRound.of(clone, pending)
        // As GitModeRunner attaches it: an arbiter's decision lands through the task's repository.
        def assembly = newAssembly(agentProperties(), VirtualTimeEquipment.on(new VirtualClock()))
                .withHostGitPush(taskGit.midRoundPush(), run)
                .withDecisionLog(taskGit.store().taskRepository(registered()), AdvisoryNote.NONE)
        def persistence = taskGit.store().attemptPersistence(workingCopy, TASK, run.rounds())
        resumed(assembly, workingCopy, kill.persistence(persistence), new DirectoryWorkspace(workingCopy), listener, kill)
    }

    /** One instance's box run as {@code ContainerRunSupport} assembles it, in a box of its own seeded at the register. */
    private TaskOutcome boxRun(RecordingEventListener listener, PendingVerification pending, String boxName, Kill kill) {
        def git = kill.git ?: runner
        def clock = new VirtualClock(LocalBoxEnvironment.EXEC_STAMP.plusSeconds(3600))
        def box = new LocalBoxEnvironment(clone, Files.createDirectories(tempDir.resolve(boxName)))
        def cell = new CurrentRound()
        // A box per round, keyed by its token (design D11 of harden-verification-integrity); a resume
        //     over an interrupted verification asks for none, as ContainerResumePreparation asks for none.
        def roundBox = new RoundBox({ RoundToken served ->
            box
        }, git, clone, TASK, cell)
        def pieces = new SandboxRunPieces(new SandboxRoundEnvironmentSource(roundBox, TestLaws.empty(), git, clone, TASK, cell, clock),
                NoCommandCheckEnvironments.SOURCE, freshBoxes(), objects(), new RemoteAttemptDelivery(git, clone, TASK), cell, pending, kill.disk, GitAttemptChanges.in(git, clone))
        def assembly = newAssembly(agentProperties(), VirtualTimeEquipment.on(clock)).withSandbox(pieces)
                .withDecisionLog(boxRepository(git), AdvisoryNote.NONE)
        def persistence = new PushBestEffortAttemptPersistence(
                new EnvironmentAttemptPersistence(roundBox, git, clone, objects(), cell, this.git.epochs(), new VirtualClock()),
                new BestEffortClosingPush(git), clone)
        resumed(assembly, clone, kill.persistence(persistence), new RecordedAttemptCommitWorkspace(cell), listener, kill)
    }

    /** The engine over the run's assembled port, from the context and the state at the register, as a resume reads them. */
    private TaskOutcome resumed(ManualRunAssembly assembly, Path lawRoot, AttemptPersistence persistence,
            Workspace workspace, RecordingEventListener listener, Kill kill) {
        def definition = pipeline()
        def binding = LawBinding.workingTree(clone)
        def described = assembly.describe(new RunOrder(lawRoot, null, definition, false), describeMedium(assembly, lawRoot),
                [], RunLaw.open(binding)) as DescribedLaw
        def childEnv = assembly.checks.childEnv(assembly.sandboxProperties.envPassthrough(), definition, [])
        def stageRounds = ExecutorAdapterSelector.stageRounds(assembly, childEnv, law(), described, definition,
                HttpRunContext.none(), RunLaw.open(binding).pinCheck())
        // As RunAssembler builds the ports: the free-space probe the run's pieces carry (none on the host), and the consult.
        def ports = new EnginePorts(kill.port(stageRounds.port()), listener, persistence, assembly.time,
                assembly.sandbox == null ? AttemptDelivery.assumedDelivered() : assembly.sandbox.attemptDelivery(),
                described.executors(), stageRounds.identity(), PendingBounds.DEFAULTS, VerifyChainEnd.unscoped(),
                assembly.sandbox == null ? RuntimeDiskProbe.noRuntime() : assembly.sandbox.diskProbe(), stageRounds.consults(),
                roundGate(definition))
        new Engine().run(definition, contextAt(REGISTER), stateAt(REGISTER), workspace, ports)
    }

    /** The task's context with every decision recorded at {@code commit}. */
    protected TaskContext contextAt(String commit) {
        TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(
                        gitOutput(clone, 'show', "${commit}:.gnomish-task/task.json")))).context()
    }

    /** The run's round port over {@code definition}: none unless a spec consults conditions (D18 of add-subscription-limit-gate). */
    protected RoundGate roundGate(PipelineDefinition definition) {
        RoundGate.none()
    }

    /**
     * A second recovery pass over the closed round changes nothing (crash-consistency item 8): the
     * recogniser names no interrupted verification, the executor is asked nothing, no round or check
     * finishes (so no ledger line), and the branch, its register and origin stay where they were.
     */
    protected void secondPassIsNoOp(String mode) {
        def before = [
            tip(),
            gitOutput(clone, 'rev-parse', REGISTER),
            originTip(),
            requests()
        ]
        def pending = recognise(mode)
        def listener = new RecordingEventListener()
        def outcome = instance(mode, listener, pending, 'box-again')
        assert pending == null
        assert outcome instanceof TaskOutcome.Completed
        assert [
            tip(),
            gitOutput(clone, 'rev-parse', REGISTER),
            originTip(),
            requests()
        ] == before
        assert listener.events.findAll {
            it instanceof EngineEvent.ExecutionFinished || it instanceof EngineEvent.CheckFinished || it instanceof EngineEvent.PendingPolled
        }.isEmpty()
    }

    protected List<String> requests() {
        StandIn.beside(link, 'heads').toFile().readLines()*.split(' ')*.take(2)*.join(' ')
    }

    protected static EngineEvent.ExecutionFinished finished(RecordingEventListener listener) {
        listener.events.find {
            it instanceof EngineEvent.ExecutionFinished
        } as EngineEvent.ExecutionFinished
    }

    protected String originTip() {
        gitOutput(clone, 'ls-remote', 'origin', 'refs/heads/' + BRANCH).split('\t')[0]
    }
}
