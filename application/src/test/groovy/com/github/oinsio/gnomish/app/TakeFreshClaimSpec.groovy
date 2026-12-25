package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.git.TaskWorktreePath
import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.git.BranchAdoption
import com.github.oinsio.gnomish.app.port.git.BranchLocation
import com.github.oinsio.gnomish.app.port.git.HostGitRounds
import com.github.oinsio.gnomish.app.port.git.TaskBranchGit
import com.github.oinsio.gnomish.app.port.git.TaskGit
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore
import com.github.oinsio.gnomish.app.port.git.TaskStoreGit
import com.github.oinsio.gnomish.app.port.git.TaskWorktreeGit
import com.github.oinsio.gnomish.app.port.pipeline.BoundTaskTier
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.app.serve.TaskEnvironmentDisposal
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.engine.Engine
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunState
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.Verdict
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedExecutor
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.pipeline.ConfigError
import com.github.oinsio.gnomish.domain.pipeline.LoadOutcome
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR9, FR11 (design D3) of add-tracker-port: the FIRST claim of a task — the branch and worktree
 * are created, the tracker's task is synthesized into a pipeline context, and the engine runs once
 * against the new worktree. This spec drives the whole fresh path to a terminal result over port
 * fakes: real {@code TakeFreshClaim} -> real {@code TakeEngineExecution} -> a real {@link Engine}
 * over the domain's scripted engine-port fakes, with the git and tracker ports scripted at the
 * edges (design D13(c) of split-into-modules).
 *
 * <p>What that buys over the composition-root lifecycle suites: the run-start HYGIENE and the
 * terminal ORDER are asserted directly — worktrees pruned and hooks neutralized before anything is
 * created, and the outcome recorded durably and the tracker finished after the engine returns.
 *
 * <p>Added by task 8.7 of split-into-modules.
 */
class TakeFreshClaimSpec extends Specification implements RunChainFakes {

    /** Every round cell the run preparation handed the store's persistence (design D22). */
    List cellsHanded = []

    @TempDir
    Path tempDir

    Path cloneDir
    RegisteredClone registeredClone

    // DirectoryWorkspace refuses a path that is not an existing directory, so the worktree the
    // fresh path resolves to is materialized here — standing in for the `git worktree add` the
    // real TaskRepository would have performed.
    def setup() {
        cloneDir = tempDir.resolve('gnomish-clone')
        registeredClone = RegisteredCloneFixture.unregistered(tempDir.resolve('home'), cloneDir)
        Files.createDirectories(cloneDir)
        Files.createDirectories(TaskWorktreePath.resolve(registeredClone, 'PROJ-1'))
        Files.createDirectories(TaskWorktreePath.resolve(registeredClone, 'PROJ-9'))
    }

    // FR1, FR3 of wire-host-mid-round-push (design D3): the host take execution attaches the
    // TaskGit bundle's mid-round push decoration — one place that covers both take entry points,
    // since fresh and resume funnel through TakeEngineExecution.run.
    def "attaches the task-git mid-round push decoration to the take run"() {
        given:
        def tracker = Mock(Tracker)
        def lifecycleStore = Mock(TaskLifecycleStore)
        def store = Stub(TaskStoreGit) {
            taskRepository(_) >> lifecycleStore
            attemptPersistence(_, _, _) >> { args ->
                cellsHanded << args[2]; new InMemoryAttemptPersistence()
            }
            readRecordedTask(_, _) >> Optional.of(LoadedBranchFixtures.documents(freshRecord(), StartStates.at('build')))
        }
        tracker.fetchTask(_) >> heldByUs()
        def attached = []
        HostGitRounds marker = Stub(HostGitRounds)
        def git = new TaskGit(store, freshBranches(), Mock(TaskWorktreeGit), marker, refreshingBaseRefGit(), new ClaimEpochBook())

        when:
        new TakeFreshClaim(slotWiring(
                        assemblyRunning(new ScriptedExecutor([completedRound()]), new Verdict.Pass(null, []), attached), git, tracker, registeredClone)).claim(
                takeOrder(readyTask(), tracker, runOrder(completingPipeline(), cloneDir)))

        then:
        attached.size() == 1
        attached[0][0].is(marker)

        and: 'the run\'s one round cell reaches both the decoration and the persistence (design D22 of migrate-verify-to-executor-contract)'
        cellsHanded.size() == 1
        attached[0][1].rounds().is(cellsHanded[0])
        attached[0][1].pending() == null
    }

    // FR9, FR11: the whole fresh path, end to end. The three things only this class sequences are
    // asserted in order — run-start hygiene BEFORE anything is created, the branch created once
    // from the synthesized tracker task, and the terminal record + tracker finish after the engine
    // returns Completed.
    def "creates the task and runs the engine once, ref-backend check first and finishing last"() {
        given:
        def tracker = Mock(Tracker)
        def lifecycleStore = Mock(TaskLifecycleStore)
        def worktrees = Mock(TaskWorktreeGit)
        def branches = Mock(TaskBranchGit)
        def disposal = Mock(TaskEnvironmentDisposal)
        def store = Stub(TaskStoreGit) {
            taskRepository(_) >> lifecycleStore
            attemptPersistence(_, _, _) >> new InMemoryAttemptPersistence()
            // Scripted, not defaulted: the port returns a record, which Spock cannot invent.
            readRecordedTask(_, _) >> Optional.of(LoadedBranchFixtures.documents(freshRecord(), StartStates.at('build')))
        }
        def executor = new ScriptedExecutor([completedRound()])
        def definition = completingPipeline()
        // The run's own revocation check re-reads the task each persist: still Working, held by us.
        tracker.fetchTask(_) >> heldByUs()

        and:
        def git = new TaskGit(
                store, branches, worktrees, HostGitRounds.NONE, refreshingBaseRefGit(), new ClaimEpochBook())

        when:
        def result = new TakeFreshClaim(slotWiring(
                        assemblyRunning(executor), git, tracker, registeredClone)).claim(
                takeOrder(readyTask(), tracker, runOrder(definition, cloneDir)))

        then: 'FR6: the clone\'s ref backend is checked before anything is written to it (design D13 of tighten-spec-contract, as amended 2026-10-13)'
        1 * branches.requireRefFormat(cloneDir)

        then: 'run-start hygiene runs before anything is created (FR17, design D11)'
        1 * worktrees.pruneWorktrees(cloneDir)

        then: 'the branch is created once from the trusted-tier default branch, then the run reaches its terminal boundary'
        1 * lifecycleStore.createTask({
            it.taskId() == 'PROJ-1'
        }, LAW_COMMIT, DEFAULT_BRANCH_PIN, _)

        then: 'FR8 of fix-terminal-receipt-convergence: the created branch is answered local by the adoption owner'
        1 * branches.locate(cloneDir, 'PROJ-1') >> new BranchLocation.Local('refs/heads/gnomish/PROJ-1')
        1 * branches.adopt(cloneDir, 'PROJ-1', new BranchLocation.Local('refs/heads/gnomish/PROJ-1')) >>
                new BranchAdoption.AlreadyLocal('PROJ-1')

        then:
        1 * lifecycleStore.apply('PROJ-1', {
            EndCommands.ends(it, RecordedOutcome.Completed, TrackerWrite.OWED)
        })
        1 * tracker.finish(REF, _)

        then: 'FR10: the destructive tail follows the write — through the one delivered cleanup (FR4 of fix-terminal-receipt-convergence)'
        1 * branches.classifyShape(cloneDir, 'PROJ-1') >> new BranchShape.Run(new RunState.CompletedUncleaned())
        1 * worktrees.environmentDisposal(registeredClone) >> disposal
        1 * lifecycleStore.finishCleanup('PROJ-1')

        then:
        1 * disposal.dispose('PROJ-1')

        and: 'the engine really ran the stage, and the result is a delivery'
        executor.requests.size() == 1
        executor.requests[0].context().taskId() == 'PROJ-1'
        result instanceof TakeResult.Delivered
    }

    // D6 of introduce-take-order (FR13 of add-base-ref-resolution): the order a fresh claim is handed
    // carries the startup definition, and the claim re-binds it to the task's own law before
    // anything runs. The startup definition here names a stage the task tier does not have, so a
    // run that kept the order it was handed would ask the executor for the wrong stage.
    def "D6: runs the engine under the task's own law, not the startup definition the order was built with"() {
        given:
        def tracker = Mock(Tracker)
        def store = Stub(TaskStoreGit) {
            taskRepository(_) >> Mock(TaskLifecycleStore)
            attemptPersistence(_, _, _) >> new InMemoryAttemptPersistence()
            readRecordedTask(_, _) >> Optional.of(LoadedBranchFixtures.documents(freshRecord(), StartStates.at('build')))
        }
        def executor = new ScriptedExecutor([completedRound()])
        tracker.fetchTask(_) >> heldByUs()
        def git = new TaskGit(
                store, freshBranches(), Mock(TaskWorktreeGit), HostGitRounds.NONE,
                refreshingBaseRefGit(), new ClaimEpochBook())

        when:
        def result = new TakeFreshClaim(slotWiring(
                        assemblyRunning(executor), git, tracker, registeredClone)).claim(
                takeOrder(readyTask(), tracker, runOrder(startupOnlyPipeline(), cloneDir)))

        then:
        executor.requests*.stage()*.name() == ['build']
        result instanceof TakeResult.Delivered
    }

    // FR9: the tracker's own task is what the run is built from — the synthesized context carries
    // the tracker taskId, so the branch, the worktree and the engine all name the same task.
    def "synthesizes the run's context from the tracker task"() {
        given:
        def tracker = Mock(Tracker)
        def lifecycleStore = Mock(TaskLifecycleStore)
        def store = Stub(TaskStoreGit) {
            taskRepository(_) >> lifecycleStore
            attemptPersistence(_, _, _) >> new InMemoryAttemptPersistence()
            // Scripted, not defaulted: the port returns a record, which Spock cannot invent.
            readRecordedTask(_, _) >> Optional.of(LoadedBranchFixtures.documents(freshRecord(), StartStates.at('build')))
        }

        and:
        tracker.fetchTask(_) >> heldByUs('PROJ-9')

        and:
        def git = new TaskGit(
                store, Stub(TaskBranchGit) {
                    locate(_, _) >> { Path clone, String taskId ->
                        new BranchLocation.Local('refs/heads/gnomish/' + taskId)
                    }
                    adopt(_, _, _) >> { Path clone, String taskId, BranchLocation location ->
                        new BranchAdoption.AlreadyLocal(taskId)
                    }
                    classifyShape(_, _) >> new BranchShape.Run(new RunState.CompletedUncleaned())
                }, Stub(TaskWorktreeGit), HostGitRounds.NONE, refreshingBaseRefGit(), new ClaimEpochBook())

        when:
        new TakeFreshClaim(slotWiring(
                        assemblyRunning(new ScriptedExecutor([completedRound()])), git, tracker, registeredClone)).claim(
                takeOrder(readyTask('PROJ-9'), tracker,
                new RunOrder(cloneDir, 'release/1.2', completingPipeline(), false)))

        then: 'the explicit --base is passed through, and the context carries the tracker taskId'
        1 * lifecycleStore.createTask({
            it.taskId() == 'PROJ-9'
        }, LAW_COMMIT, new BasePin('release/1.2', BaseRefKind.BRANCH, BaseRule.EXPLICIT_ARGUMENT), _)
        1 * tracker.finish(REF, _)
    }

    // FR1, design D2 of fix-envelope-medium: this run committed the envelope moments earlier, in
    //     createTask, so an empty read at the new branch's HEAD is an invariant violation rather
    //     than the delivered route the tracker-driven resume has. It is reported as the
    //     application's own impossible-state error, naming the task and the worktree.
    def "FR1: the fresh claim reports an impossible state when the tip it just wrote carries no envelope"() {
        given:
        def tracker = Mock(Tracker)
        def store = Stub(TaskStoreGit) {
            taskRepository(_) >> Mock(TaskLifecycleStore)
            attemptPersistence(_, _, _) >> new InMemoryAttemptPersistence()
            readRecordedTask(_, _) >> Optional.empty()
        }
        tracker.fetchTask(_) >> heldByUs()
        def git = new TaskGit(
                store, freshBranches(), Mock(TaskWorktreeGit), HostGitRounds.NONE, refreshingBaseRefGit(), new ClaimEpochBook())

        when:
        new TakeFreshClaim(slotWiring(
                        assemblyRunning(new ScriptedExecutor([completedRound()])), git, tracker, registeredClone)).claim(
                takeOrder(readyTask(), tracker, runOrder(completingPipeline(), cloneDir)))

        then:
        def ex = thrown(InternalErrorException)
        ex.message.contains('PROJ-1')
        ex.message.contains('absent at HEAD')
        ex.message.contains(TaskWorktreePath.resolve(registeredClone, 'PROJ-1').toString())
    }

    // FR13 of add-base-ref-resolution: once the base is resolved and refreshed, the task tier is
    // read from ITS law binding — an invalid load there parks the task instead of creating
    // anything, the same way TaskTierLawSpec proves for TaskTierLaw.bind directly, but exercised
    // here through the fresh-claim call site that has to route that outcome (TakeFreshClaim.claimAt).
    // Scenario: tracker/tracker-take / A task-tier law load error parks the task
    // Scenario: serve/factory-serve / A broken task base is parked, never released
    def "parks the task when the resolved base's own law fails to load, creating nothing"() {
        given:
        def tracker = Mock(Tracker)
        def lifecycleStore = Mock(TaskLifecycleStore)
        def store = Stub(TaskStoreGit) {
            taskRepository(_) >> lifecycleStore
        }
        def errors = [
            new ConfigError('config.yaml', 'pipeline', 'broken pipeline.yaml')
        ]
        def invalidAssembly = [
            bindTaskTier: { binding ->
                new BoundTaskTier(new LoadOutcome.Invalid(errors), LAW_COMMIT)
            },
            timeEquipment: { -> VirtualTimeEquipment.create() },
        ] as RunAssembly

        and:
        def git = new TaskGit(
                store, freshBranches(), Mock(TaskWorktreeGit), HostGitRounds.NONE, refreshingBaseRefGit(), new ClaimEpochBook())

        when:
        def result = new TakeFreshClaim(slotWiring(
                        invalidAssembly, git, tracker, registeredClone)).claim(
                takeOrder(readyTask(), tracker, runOrder(completingPipeline(), cloneDir)))

        then: 'parked, never having created the branch or reached the engine'
        0 * lifecycleStore.createTask(*_)
        1 * tracker.park(REF, _, _)
        result instanceof TakeResult.AwaitingHuman
    }

    /**
     * The task-branch port of a fresh claim: the adoption owner answers the created branch already
     * local, and the delivered cleanup reads an already-cleaned tip.
     */
    private TaskBranchGit freshBranches() {
        Stub(TaskBranchGit) {
            classifyShape(_, _) >> new BranchShape.Delivered()
            locate(_, _) >> { Path clone, String taskId ->
                new BranchLocation.Local('refs/heads/gnomish/' + taskId)
            }
            adopt(_, _, _) >> { Path clone, String taskId, BranchLocation location ->
                new BranchAdoption.AlreadyLocal(taskId)
            }
        }
    }
}
