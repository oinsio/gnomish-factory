package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.port.git.*
import com.github.oinsio.gnomish.app.port.git.BranchAdoption
import com.github.oinsio.gnomish.app.port.git.HostGitRounds
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.app.serve.TaskEnvironmentDisposal
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunState
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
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
 * FR2, FR9, FR10 of harden-task-branch-contract: every recoverable shape reaches the loaded-branch
 * table, and the one shape that is already delivered — {@code CompletedUncleaned} — finishes through
 * the intent→effect→receipt tail instead of the engine.
 *
 * <p>Sibling of {@code TakeShapeRoutingSpec}, which owns the shapes the table REFUSES. This one owns
 * the shapes it accepts: that each of them is routed at all (the sealed switch names five, and a
 * spec that only ever passes {@code Created} would let four of them rot), and that the delivered tip
 * pays no engine round while still committing its cleanup (NFR-C1).
 */
class TakeResumeShapeTailSpec extends Specification implements RunChainFakes {

    @TempDir
    Path tempDir

    RegisteredClone registeredClone
    Path worktree

    Tracker tracker = Mock(Tracker)
    TaskLifecycleStore lifecycleStore = Mock(TaskLifecycleStore)
    TaskBranchGit branches = Stub(TaskBranchGit)
    TaskWorktreeGit worktrees = Mock(TaskWorktreeGit)
    TaskEnvironmentDisposal disposal = Mock(TaskEnvironmentDisposal)
    TaskStoreGit store = Stub(TaskStoreGit)
    ScriptedExecutor executor = new ScriptedExecutor([completedRound()])

    /** The {@code task.json} the resumed branch carries; reassigned per scenario before chain(). */
    def record = freshRecord()

    /** The round journal the store hands the run; reassigned by the scenario that aborts. */
    AttemptPersistence journal = new InMemoryAttemptPersistence()

    /** What the worktree's state.json read answers; reassigned by the scenario that deletes it. */
    Closure<Optional<TaskState>> recordedState = {
        Optional.of(StartStates.at('build'))
    }

    BaseRefGit baseRefGit = resumingBaseRefGit()

    def setup() {
        registeredClone = RegisteredCloneFixture.unregistered(tempDir.resolve('home'), CLONE_DIR)
        worktree = tempDir.resolve('worktrees').resolve('PROJ-1')
        Files.createDirectories(worktree)
        branches.locate(_, _) >> new BranchLocation.Local('refs/heads/gnomish/PROJ-1')
        branches.adopt(_, _, _) >> { Path clone, String taskId, BranchLocation location ->
            new BranchAdoption.AlreadyLocal(taskId)
        }
        worktrees.ensureWorktree(_, _) >> worktree
        worktrees.salvage(_) >> Stub(WorktreeSalvager)
        worktrees.interruptedVerification(_, _) >> Optional.empty()
        worktrees.environmentDisposal(_) >> disposal
        // The tip a completion's cleanup reads at the registered commit: the Completed envelope
        // is still there behind every finish these scenarios reach.
        branches.classifyShape(_, _) >> new BranchShape.Run(new RunState.CompletedUncleaned())
        store.taskRepository(_) >> lifecycleStore
        store.attemptPersistence(_, _, _) >> { journal }
        store.readRecordedState(_, _) >> { recordedState() }
        store.readRecordedTask(_, _) >> {
            Optional.ofNullable(record).map {
                new RecordedTask(it, recordedState())
            }
        }
        tracker.fetchTask(_) >> heldByUs()
    }

    /** The real host resume chain over the ports above. */
    private TakeDispositionResume chain() {
        def git = new TaskGit(store, branches, worktrees, HostGitRounds.NONE, baseRefGit, new ClaimEpochBook())
        def runner = new TakeResumeRunner(slotWiring(assemblyRunning(executor), git, tracker, registeredClone))
        def mechanics = new HostResumeMechanics(runner, git, registeredClone)
        new TakeDispositionResume(mechanics, new TakeDecisionResume(mechanics), git, VirtualTimeRetries.terminalWrite())
    }

    private TakeResult resume(BranchShape shape) {
        chain().resumeExisting(takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), shape)
    }

    // FR2: the sealed switch routes five shapes into the loaded-branch table, and each of them
    // really resumes — a table entry no spec ever selects is an entry nothing holds to its meaning.
    // Parked and CompletedUncleaned are additionally the non-clean arm, whose failures are named as
    // failed recoveries (FR14), so passing them here exercises that arm too.
    def "FR2: a #shape.class.simpleName branch resumes through the loaded-branch table"() {
        when:
        def result = resume(shape)

        then: 'the run reached its terminal boundary through the engine'
        result instanceof TakeResult.Delivered
        executor.requests.size() == 1
        1 * tracker.finish(REF, _)

        where:
        shape << [
            new BranchShape.Run(new RunState.Created()),
            new BranchShape.Run(new RunState.InProgress()),
            new BranchShape.Run(new RunState.Answered()),
            new BranchShape.Run(new RunState.Parked()),
        ]
    }

    // FR9, FR10, NFR-C1: the tip records Completed with its envelope still there — the kill window
    // between the outcome commit and the tracker finish. The deferred finish is written and the
    // cleanup commit and worktree disposal follow it, with no engine round paid for work already
    // delivered.
    // Scenario: git/git-task-persistence / Kill between outcome and cleanup does not re-run the final stage
    // Scenario: tracker/tracker-take / Kill between Completed and cleanup costs no re-run
    def "FR9: a CompletedUncleaned tip finishes and cleans up without re-entering the engine"() {
        given:
        record = recordWith(new RecordedOutcome.Completed())

        when:
        def result = resume(new BranchShape.Run(new RunState.CompletedUncleaned()))

        then: 'the deferred finish is written, then its destructive tail runs'
        1 * tracker.finish(REF, _)

        then: 'the one delivered cleanup: the cleanup commit, then the worktree keyed by the task'
        1 * lifecycleStore.finishCleanup('PROJ-1')

        then:
        1 * disposal.dispose('PROJ-1')

        and: 'no paid round was re-run'
        result instanceof TakeResult.Delivered
        executor.requests.isEmpty()
    }

    // FR1, FR5 of fix-envelope-medium: the tip carries task.json, so readRecordedTask answers a
    // PRESENT record and the loaded-branch table takes the uncleaned finish. The delivered
    // reconcile is what an EMPTY answer means, and the two routes are one branch apart in
    // TakeLoadedBranchRoutes — since the port stopped reporting absence as an I/O failure, the
    // typed value is the only thing that tells them apart, so the wrong route would silently
    // re-read branch history instead of the tip the caller just classified.
    def "FR1, FR5: a present Completed record routes to finishUncleaned, never to deliverCompleted"() {
        given: 'a tip recording Completed, with a recorded state past the first stage'
        record = recordWith(new RecordedOutcome.Completed())
        recordedState = {
            Optional.of(StartStates.at('deploy'))
        }
        and: 'the delivered route, if taken, says so loudly instead of answering a dummy state'
        branches.readDelivered(_, _) >> {
            throw new AssertionError(
            'deliverCompleted was taken: a present Completed record must route to finishUncleaned' as Object)
        }

        when:
        def result = resume(new BranchShape.Run(new RunState.CompletedUncleaned()))

        then: 'the uncleaned finish ran — the deferred write and its destructive tail'
        1 * tracker.finish(REF, _)
        1 * lifecycleStore.finishCleanup('PROJ-1')

        and: 'the report carries the state the tip recorded, not a fabricated or re-read one'
        result instanceof TakeResult.Delivered
        ((TakeResult.Delivered) result).finalState() == StartStates.at('deploy')
    }

    // FR9, FR15: the cleanup commit deletes .gnomish-task/ from the tip, so the delivered state
    // must be read BEFORE it — a read after the delete finds nothing and falls back to the
    // pre-contract fabrication, reporting a first-stage state for a delivered task.
    // Scenario: tracker/tracker-take / Delivered state is read at the tip while the envelope is still there
    def "FR9: the delivered state is the one recorded on the tip, read before the cleanup deletes it"() {
        given: 'a tip whose recorded state is past the first stage, and a store that loses it on cleanup'
        record = recordWith(new RecordedOutcome.Completed())
        def cleaned = false
        lifecycleStore.finishCleanup('PROJ-1') >> { cleaned = true }
        // FR5 of fix-envelope-medium: after the cleanup commit the tip carries no envelope, so the
        // read answers empty — the typed absence HostResumeMechanics turns into the first-stage
        // fabrication. Reading the state before the cleanup is what keeps that fabrication away
        // from a delivered task's disposal.
        recordedState = {
            cleaned ? Optional.<TaskState> empty() : Optional.of(StartStates.at('deploy'))
        }

        when:
        def result = resume(new BranchShape.Run(new RunState.CompletedUncleaned()))

        then: 'the cleanup ran, and the delivery reports the recorded state, not a fabricated first-stage one'
        cleaned
        ((TakeResult.Delivered) result).finalState() == StartStates.at('deploy')
    }

    // FR10: an Aborted run has no external effect to sequence around — its tracker write is
    // best-effort and carries no marker — so the whole record-then-dispose pair runs as one step.
    // The worktree survives it (FR6 of add-git-workflow): an aborted run is evidence to look at.
    def "FR10: an aborted run records its outcome and disposes by outcome, in one step"() {
        given: 'a round journal that cannot be written, which the engine turns into Aborted'
        journal = { String taskId, TaskState state, ToolTrace trace ->
            throw new IllegalStateException('journal unwritable')
        } as AttemptPersistence

        when:
        def result = resume(new BranchShape.Run(new RunState.InProgress()))

        then:
        1 * lifecycleStore.apply('PROJ-1', {
            EndCommands.ends(it, RecordedOutcome.Aborted, TrackerWrite.OWED)
        })

        then:
        1 * worktrees.cleanUp(CLONE_DIR, worktree, _ as TaskOutcome.Aborted)

        and:
        result instanceof TakeResult.Aborted
    }
}
