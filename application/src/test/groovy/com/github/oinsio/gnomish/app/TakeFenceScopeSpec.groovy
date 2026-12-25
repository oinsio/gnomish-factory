package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.port.git.BranchAdoption
import com.github.oinsio.gnomish.app.port.git.BranchLocation
import com.github.oinsio.gnomish.app.port.git.HostGitRounds
import com.github.oinsio.gnomish.app.port.git.TaskBranchGit
import com.github.oinsio.gnomish.app.port.git.TaskGit
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore
import com.github.oinsio.gnomish.app.port.git.TaskStoreGit
import com.github.oinsio.gnomish.app.port.git.TaskWorktreeGit
import com.github.oinsio.gnomish.app.port.git.WorktreeSalvager
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.engine.RunState
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedExecutor
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeRetries
import com.github.oinsio.gnomish.domain.engine.port.AttemptPersistence
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * NG6, FR4 of fix-lifecycle-push: WHICH terminal outcomes the pre-park delivery fence guards. Only
 * a marker-bearing park (Escalated/Paused) is fenced; the two outcomes NG6 names — {@code
 * Completed} and {@code Aborted} — carry no pending tracker write to protect and leave no park for
 * another instance to reconcile from, so they stay purely best-effort and never spend the fence's
 * extra refs read.
 *
 * <p>Sibling of {@code TakeResumeReplicationSpec}, which owns what the fence DOES once it runs.
 */
class TakeFenceScopeSpec extends Specification implements RunChainFakes {

    @TempDir
    Path tempDir

    RegisteredClone registeredClone
    Path worktree

    /** The round journal the store hands the run; assignable, since setup() stubs the port once. */
    AttemptPersistence journal = new InMemoryAttemptPersistence()

    Tracker tracker = Mock(Tracker)
    TaskLifecycleStore lifecycleStore = Mock(TaskLifecycleStore)
    TaskBranchGit branches = Mock(TaskBranchGit)
    TaskWorktreeGit worktrees = Stub(TaskWorktreeGit)
    TaskStoreGit store = Stub(TaskStoreGit)

    def setup() {
        registeredClone = RegisteredCloneFixture.unregistered(tempDir.resolve('home'), CLONE_DIR)
        worktree = tempDir.resolve('worktrees').resolve('PROJ-1')
        Files.createDirectories(worktree)
        branches.locate(_, _) >> new BranchLocation.Local('refs/heads/gnomish/PROJ-1')
        branches.adopt(_, _, _) >> { Path clone, String taskId, BranchLocation location ->
            new BranchAdoption.AlreadyLocal(taskId)
        }
        branches.classifyShape(_, _) >> new BranchShape.Run(new RunState.InProgress())
        worktrees.ensureWorktree(_, _) >> worktree
        worktrees.salvage(_) >> Stub(WorktreeSalvager)
        store.taskRepository(_) >> lifecycleStore
        store.attemptPersistence(_, _, _) >> { journal }
        store.readRecordedState(_, _) >> Optional.of(StartStates.at('build'))
        store.readRecordedTask(_, _) >> Optional.of(LoadedBranchFixtures.documents(recordWith(null, null, false), StartStates.at('build')))
        tracker.fetchTask(_) >> heldByUs()
    }

    /** The real host resume chain over the ports above. */
    private TakeDispositionResume chain() {
        def git = new TaskGit(store, branches, worktrees, HostGitRounds.NONE, resumingBaseRefGit(), new ClaimEpochBook())
        def runner = new TakeResumeRunner(
                slotWiring(assemblyRunning(new ScriptedExecutor([completedRound()])), git, tracker, registeredClone))
        def mechanics = new HostResumeMechanics(runner, git, registeredClone)
        new TakeDispositionResume(mechanics, new TakeDecisionResume(mechanics), git, VirtualTimeRetries.terminalWrite())
    }

    // Scenario: git/git-task-persistence / Completed and Aborted outcomes run no fence
    def "a #outcome run runs no delivery fence"() {
        given: 'a round journal that decides whether the run delivers or aborts'
        journal = roundJournal

        when:
        def result = chain().resumeExisting(
                takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), new BranchShape.Run(new RunState.InProgress()))

        then:
        0 * branches.fenceParkDelivery(_, _)
        expected.isInstance(result)

        where:
        outcome | roundJournal | expected
        'delivered' | new InMemoryAttemptPersistence() | TakeResult.Delivered
        'aborted' | unwritableJournal() | TakeResult.Aborted
    }

    /**
     * A round journal that cannot be written — the engine turns the persist failure into {@code
     * Aborted}, the one non-park outcome no scripted executor can produce (an executor that throws
     * escalates as {@code CannotExecute}, which IS a fenced park).
     */
    private static AttemptPersistence unwritableJournal() {
        [
            persist: { String taskId, TaskState state, ToolTrace trace ->
                throw new IllegalStateException('journal unwritable')
            }
        ] as AttemptPersistence
    }
}
