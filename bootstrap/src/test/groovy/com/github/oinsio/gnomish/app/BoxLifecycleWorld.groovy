package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.EnvironmentRoundSnapshot
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.adapter.git.RegisteredCommitWrite
import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.app.port.agent.RoundClose
import com.github.oinsio.gnomish.app.port.agent.RoundEnvironmentSource
import com.github.oinsio.gnomish.app.port.agent.TerminalClose
import com.github.oinsio.gnomish.app.port.git.PendingVerification
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.sandboxlifecycle.OwnershipFixture
import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.EntryExplanation
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.fake.RoundStates
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.gitobjects.TreeEdit
import com.github.oinsio.gnomish.sandbox.ExecCommand
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.sandbox.StderrPolicy
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.sandbox.environment.OwnershipMode
import com.github.oinsio.gnomish.sandbox.environment.StampFixture
import com.github.oinsio.gnomish.testfixtures.TestLaws
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.InstantSource

/**
 * The world of {@link BoxLifecycleKillPointSpec} on a real Docker daemon and a bare origin: a dying
 * instance that drives one task's round box through the production components, step by step, and
 * the two recovery owners of the box states it leaves — the sweep (an ownership verdict that holds no
 * tenure of the task) and the next instance's resume ({@link ContainerResumePreparation}), under a
 * tenure of its own. A kill is the dying instance doing no further step.
 */
final class BoxLifecycleWorld implements BareGitRepoFixture {

    static final String STAGE = 'work'

    /** The resuming instance's tenure: another epoch than the dying instance's {@link StampFixture#EPOCH}. */
    static final ClaimEpochSource NEXT_TENURE = { String id ->
        Optional.of(new ClaimEpoch(8L))
    } as ClaimEpochSource

    final Path root
    final Path cloneDir
    final String taskId
    final FactoryProperties factory = new FactoryProperties(null, null, null, null)
    final SandboxProperties sandbox
    final GitProcessRunner git = new GitProcessRunner()

    /** The dying instance's support, and its round box's container once created. */
    ContainerRunSupport dying
    String box
    RoundEnvironmentSource.Round round

    BoxLifecycleWorld(Path root, String taskId) {
        this.root = root
        this.taskId = taskId
        this.cloneDir = initWorkingRepo(root, 'box-lifecycle-project')
        commit(cloneDir, 'seed.txt', 'seed')
        addOrigin(cloneDir, root)
        // A minimum age of 1ms so the sweep judges boxes seconds old; the retention age stays a week.
        this.sandbox = sandboxWith(Duration.ofDays(7))
    }

    /** The sandbox config with {@code keptAge}; a free-bytes share of 100 % makes every free-space probe refuse. */
    SandboxProperties sandboxWith(Duration keptAge, Integer freeBytesPercent = null) {
        new SandboxProperties(FakeAgentSandboxImage.ensureBuilt('plain-round'), null, null, null, [], false, null,
        Duration.ofMillis(1), keptAge, Duration.ofHours(24), freeBytesPercent, null)
    }

    /** The dying instance claims the task under {@link StampFixture#EPOCH} and creates its branch. */
    BoxLifecycleWorld created() {
        dying = ContainerSupportFixture.direct(cloneDir, taskId, sandbox, factory, OwnershipMode.TRACKED, StampFixture.HELD)
        dying.taskRepository().createTask(new TaskContext(taskId, UntrustedText.tracker('title'), UntrustedText.tracker('body'), []),
        TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at(STAGE))
        this
    }

    /** The round opens in a box created for it, and the gnome runs {@code script} there. */
    TaskExecutionEnvironment opened(String script) {
        def stage = new StageDefinition(STAGE, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model-x', [:]),
        'instructions.md', [], new AutonomyLimits(3), AdvancementMode.AUTO)
        def request = new StageExecutor.Request(new TaskContext(taskId, UntrustedText.tracker('title'),
                UntrustedText.tracker('body'), []), stage, new DirectoryWorkspace(Files.createTempDirectory(root, 'ws')), 0, [], new EntryExplanation.NoReason())
        round = dying.pieces(null, TestLaws.empty()).executorRounds().openRound(request)
        box = ContainerE2eDocker.named('box', taskId)
        inBox(script)
        round.environment()
    }

    void inBox(String script) {
        def handle = round.environment().exec(new ExecCommand(['sh', '-c', script], [:], null, StderrPolicy.MERGED))
        handle.output().stream().readAllBytes()
        assert handle.waitForExit() == 0
    }

    /** The round's closing snapshot alone — the harvest — with no stop after it: a kill between the two. */
    String harvestedOnly() {
        new EnvironmentRoundSnapshot(round.environment(), git, cloneDir, dying.pieces(null, TestLaws.empty()).rounds())
                .snapshot(taskId, STAGE, 0, RoundClose.VERIFIABLE)
    }

    /** The round's production close: the snapshot harvested, then the box stopped (design D13). */
    void closed() {
        round.closeRound(TerminalClose.VERIFIABLE)
    }

    /** The round's record after its checks, built from objects in the factory clone (design D19). */
    void persisted() {
        def key = new AttemptKey(taskId, STAGE, 0)
        dying.persistence().persist(taskId, RoundStates.recorded(key), new ToolTrace(key, []))
    }

    /** A factory commit on the register that changes {@code files}, under the dying tenure: another writer of the branch. */
    void factoryCommit(Map<String, String> files) {
        def objects = GitObjects.open(cloneDir.resolve('.git'), Files.createTempDirectory(root, 'objects'))
        new RegisteredCommitWrite(objects, StampFixture.HELD, new VirtualClock()).land(taskId, 'gnomish: task resumed',
                register(), files.collect { path, content ->
                    new TreeEdit.PutFile(path, content.bytes)
                })
    }

    /** One sweep pass that holds no tenure of the task, with the retention age {@code keptAge}. */
    String swept(Duration keptAge = Duration.ofDays(7)) {
        // Docker's timestamps have second precision: a real pause keeps every object past the 1ms minimum age.
        Thread.sleep(1500)
        // real-time-wiring: a real Docker daemon stamps the objects' creation on the wall clock, and the
        //     pass ages them against its clock; the end-to-end layer needs the same time.
        SandboxLifecyclePassFactory.create(sandboxWith(keptAge), factory, InstantSource.system())
                .run(cloneDir, OwnershipFixture.holding())
    }

    /** The next instance's resume settles the boxes an earlier tenure left; what the register names. */
    PendingVerification resumed(boolean discardWork = false) {
        def next = ContainerSupportFixture.direct(cloneDir, taskId, sandbox, factory, OwnershipMode.TRACKED, NEXT_TENURE)
        ContainerResumePreparation.prepare(next, discardWork, new Position.AtStage(STAGE), taskId)
    }

    /** The second pickup finds nothing to do: neither the runtime nor the branch moves. */
    void secondPassIsNoOp() {
        def before = footprint()
        swept()
        resumed()
        assert footprint() == before
    }

    /** What a pickup can change: the task's objects, the branch, its register and the salvage commits. */
    Map footprint() {
        [objects : ContainerE2eDocker.taskObjects(taskId).sort(), tip: tip(), register: register(),
            salvages: gitOutput(cloneDir, 'log', '--format=%H', '--grep', '^gnomish: salvage$', branch()).readLines()]
    }

    String branch() {
        TaskIdSanitizer.branchName(taskId)
    }

    String tip() {
        gitOutput(cloneDir, 'rev-parse', 'refs/heads/' + branch())
    }

    String register() {
        gitOutput(cloneDir, 'rev-parse', 'refs/gnomish-factory/' + TaskIdSanitizer.sanitize(taskId))
    }

    String show(String path) {
        gitOutput(cloneDir, 'show', tip() + ':' + path)
    }

    boolean running() {
        ContainerE2eDocker.containerRunning(box)
    }

    boolean kept() {
        ContainerE2eDocker.containerExists(box) && !running()
    }
}
