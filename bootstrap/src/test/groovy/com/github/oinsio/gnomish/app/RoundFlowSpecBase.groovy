package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.agent.HostRoundEnvironmentSource
import com.github.oinsio.gnomish.adapter.check.http.HttpRunContext
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.DenialCursorSource
import com.github.oinsio.gnomish.adapter.git.EnvironmentAttemptPersistence
import com.github.oinsio.gnomish.adapter.git.GitAttemptPersistence
import com.github.oinsio.gnomish.adapter.git.GitObjectsTaskRepository
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.adapter.git.LocalBoxEnvironment
import com.github.oinsio.gnomish.adapter.git.RoundBox
import com.github.oinsio.gnomish.adapter.git.SandboxRoundEnvironmentSource
import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.adapter.law.PipelineLaw
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.app.port.git.CurrentRound
import com.github.oinsio.gnomish.app.port.git.RunRound
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.Engine
import com.github.oinsio.gnomish.domain.engine.EnginePorts
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.fake.CheckRouting
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedCheckRounds
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.port.AttemptPersistence
import com.github.oinsio.gnomish.domain.engine.port.RoundIdentity
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.sandbox.AdapterBinding
import com.github.oinsio.gnomish.sandbox.BindingNames
import com.github.oinsio.gnomish.sandbox.CapabilityPassport
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.testfixtures.TestChildEnvironment
import com.github.oinsio.gnomish.testfixtures.TestLaws
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.Optional
import spock.lang.Specification
import spock.lang.TempDir

/**
 * The shared medium of the round flow specs: the domain {@link Engine} over the real round
 * adapters of a {@code gnomish run}, in either mode. Sandboxed: the {@code claude} entry's stage half ({@link ClaudeStageFixture}) with the
 * fake agent, {@link SandboxRoundEnvironmentSource} over a {@link RoundBox}, {@link
 * EnvironmentAttemptPersistence}, and a box that is either a {@link LocalBoxEnvironment} (real
 * clone, in-box commits, harvest; no daemon) seen through an {@link ObservedBox}, or whatever a
 * spec hands the round box. Host: the executor's host round source over a git worktree of the factory
 * clone, and {@link GitAttemptPersistence}. The model is {@code ContainerContinuationMedium}; the
 * check rounds are the ones a spec hands in — scripted, or the run's check dispatch — the rounds and
 * their commits are real. Claimless, as a {@code run} is.
 */
abstract class RoundFlowSpecBase extends Specification implements BareGitRepoFixture, AppAssemblyFixture {

    static final String TASK = FakeAgentSupport.defaultTaskContext().taskId()
    static final String BRANCH = TaskIdSanitizer.branchName(TASK)
    static final PipelineLaw LAW = PipelineLaw.ofContent(['instructions.md': 'Do the thing.'])

    @TempDir
    Path tempDir

    final GitProcessRunner runner = new GitProcessRunner()
    final CurrentRound rounds = new CurrentRound()
    Path clone

    def setup() {
        clone = initWorkingRepo(tempDir, 'clone')
        commit(clone, 'seed.txt', 'seed')
        new GitObjectsTaskRepository(objects(), new GitProcessRunner(), clone, new VirtualClock(Instant.parse('2026-01-01T00:00:00Z')),
                ClaimEpochSource.NONE, DenialCursorSource.NONE)
                .createTask(FakeAgentSupport.defaultTaskContext(), TaskStart.commit(clone, 'HEAD'),
                TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), TaskState.atStageStart('build'))
    }

    /** A box over a real clone of the task branch, observed. */
    ObservedBox localBox() {
        new ObservedBox(new LocalBoxEnvironment(clone, Files.createDirectories(tempDir.resolve('box'))))
    }

    /** One stage, {@code build}, with one command check and the given attempt limit. */
    static PipelineDefinition pipeline(int attempts) {
        def stage = new StageDefinition('build', 'purpose', [], [],
        new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'claude-fake-main-1', [:]),
        'instructions.md', [
            VerifyChecks.command('make check')
        ], new AutonomyLimits(attempts), AdvancementMode.AUTO)
        new PipelineDefinition('1.0.0', new AutonomyLimits(attempts), [stage])
    }

    /** Runs the pipeline to its outcome, the fake agent playing {@code scenario} in {@code box}. */
    TaskOutcome run(PipelineDefinition definition, TaskExecutionEnvironment box, String scenario,
            ScriptedCheckRounds checks) {
        run(definition, box, FakeAgentSupport.propertiesFor(scenario), checks)
    }

    /** Runs the pipeline to its outcome, {@code agent}'s binary playing the rounds in {@code box}. */
    TaskOutcome run(PipelineDefinition definition, TaskExecutionEnvironment box, FactoryProperties agent,
            ScriptedCheckRounds checks) {
        // The round box keyed by each round's token (design D11 of harden-verification-integrity): the
        //     spec's one box is handed to every round, and each materialize makes it a box of its own.
        def roundBox = new RoundBox({ RoundToken served ->
            box
        }, runner, clone, TASK, rounds)
        def source = new SandboxRoundEnvironmentSource(roundBox, TestLaws.empty(), runner, clone, TASK, rounds, new VirtualClock())
        // Ahead of the fixed instant the local box stamps process starts with, so wall time is positive.
        def executor = ClaudeStageFixture.executor(agent, new VirtualClock(LocalBoxEnvironment.EXEC_STAMP.plusSeconds(3600)), ChildEnvAllowlist.none(), LAW, source)
        def persistence = new EnvironmentAttemptPersistence({
            -> Optional.of(box)
        }, runner, clone, objects(), rounds, ClaimEpochSource.NONE, new VirtualClock())
        engine(definition, CheckRouting.of(executor, checks), persistence, Files.createDirectories(tempDir.resolve('workspace')),
                source.identity())
    }

    /** A git worktree of the factory clone on the task branch: the host adapter's working copy. */
    Path worktree() {
        def path = tempDir.resolve('worktree')
        gitOutput(clone, 'worktree', 'add', path.toString(), BRANCH)
        path
    }

    /** Runs the pipeline in host mode over {@code worktree}, the agent being {@code agent}'s binary. */
    TaskOutcome runHost(PipelineDefinition definition, Path worktree, FactoryProperties agent,
            StageExecutor checks) {
        def clock = new VirtualClock()
        // The git-mode host wiring through its production owner (testing.md, "Fixtures assemble
        // through production owners"): the bundle's host-git decoration mints the tokens over the
        // host round source and snapshots a completed round outside the executor, as the run
        // assembly wires it (design D22 of migrate-verify-to-executor-contract). One cell per run,
        // shared by the round source, the snapshot and the persistence.
        def cell = new CurrentRound()
        def hostGit = TaskGitFixture.real(runner).midRoundPush()
        def rounds = hostGit.decorate(new HostRoundEnvironmentSource(clock, TestChildEnvironment.hostAllowlist(), TestLaws.empty()), cell)
        def executor = hostGit.snapshotting(ClaudeStageFixture.executor(agent, clock, TestChildEnvironment.hostAllowlist(), LAW, rounds, cell), cell)
        engine(definition, CheckRouting.of(executor, checks),
                new GitAttemptPersistence(runner, worktree, TASK, ClaimEpochSource.NONE, cell, clock), worktree, rounds.identity())
    }

    /**
     * Runs the pipeline in host mode over {@code worktree} as a git-mode {@code run} assembles it,
     * through the production owners (testing.md, "Fixtures assemble through production owners"): the
     * assembly over {@code agent} with the bundle's host-git decoration and the run's one round cell,
     * the law described by {@link ManualRunAssembly#describe}, the run's child environment from the
     * check equipment, and {@link ExecutorAdapterSelector#stageRounds}'s one port — so the stage
     * chain, the check dispatch, its registry, the run's built-ins and the round equipment (the cell
     * as the last registered commit) are the ones the run builds. The law's pins are read from the
     * clone's working tree.
     */
    TaskOutcome runHostAssembled(PipelineDefinition definition, Path worktree, FactoryProperties agent) {
        def clock = new VirtualClock()
        def run = RunRound.of(clone, null)
        def assembly = newAssembly(agent, VirtualTimeEquipment.on(clock))
                .withHostGitPush(TaskGitFixture.real(runner).midRoundPush(), run)
        def binding = LawBinding.workingTree(clone)
        def described = assembly.describe(new RunOrder(worktree, null, definition, false), new DescribeMedium.Host(worktree),
                [], RunLaw.open(binding)) as DescribedLaw
        def childEnv = assembly.checks.childEnv(assembly.sandboxProperties.envPassthrough(), definition, [])
        def rounds = ExecutorAdapterSelector.stageRounds(assembly, childEnv, LAW, described, definition,
                HttpRunContext.none(), RunLaw.open(binding).pinCheck())
        engine(definition, rounds.port(), new GitAttemptPersistence(runner, worktree, TASK, ClaimEpochSource.NONE,
                run.rounds(), clock), worktree, rounds.identity())
    }

    /** Runs the pipeline to its outcome through {@code port}, the engine's one port for stage and check rounds. */
    static TaskOutcome engine(PipelineDefinition definition, StageExecutor port, AttemptPersistence persistence,
            Path workspace, RoundIdentity identity) {
        def ports = new EnginePorts(port, new RecordingEventListener(), persistence, VirtualTimeEquipment.on(new VirtualClock()), identity)
        new Engine().run(definition, FakeAgentSupport.defaultTaskContext(), TaskState.atStageStart('build'),
                new DirectoryWorkspace(workspace), ports)
    }

    String tip() {
        gitOutput(clone, 'rev-parse', 'refs/heads/' + BRANCH)
    }

    GitObjects objects() {
        GitObjects.open(clone.resolve('.git'), Files.createTempDirectory(tempDir, 'index'))
    }
}
