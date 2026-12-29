package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.port.git.BranchAdoption
import com.github.oinsio.gnomish.app.port.git.BranchLocation
import com.github.oinsio.gnomish.app.port.git.DeliveredBranchState
import com.github.oinsio.gnomish.app.port.git.DeliveredRecord
import com.github.oinsio.gnomish.app.port.git.HostGitRounds
import com.github.oinsio.gnomish.app.port.git.ParkDeliveryVerdict
import com.github.oinsio.gnomish.app.port.git.TaskBranchGit
import com.github.oinsio.gnomish.app.port.git.TaskGit
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore
import com.github.oinsio.gnomish.app.port.git.TaskRecord
import com.github.oinsio.gnomish.app.port.git.TaskStoreGit
import com.github.oinsio.gnomish.app.port.git.TaskWorktreeGit
import com.github.oinsio.gnomish.app.port.git.WorktreeSalvager
import com.github.oinsio.gnomish.app.port.run.ContainerRuntimeProbe
import com.github.oinsio.gnomish.app.port.run.SandboxRunPieces
import com.github.oinsio.gnomish.app.port.run.SandboxRunSupport
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.RunState
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.fake.FakeWorkspace
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedExecutor
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeRetries
import com.github.oinsio.gnomish.gitobjects.MissingObjectException
import com.github.oinsio.gnomish.sandbox.AdapterBindingRegistry
import com.github.oinsio.gnomish.sandbox.BindingProperties
import com.github.oinsio.gnomish.sandbox.BindingTrustTable
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * `tracker-take` "One resume routing table for both execution modes", as one identity: the same
 * branch record is resumed through the shared table ({@link TakeDispositionResume}) once over host
 * mechanics and once over container mechanics, and the two runs are compared — the tracker effect
 * each produced and the engine rounds each paid for. {@code TakeResumeRoutingSpec} and
 * {@code TakeContainerResumeRoutingSpec} prove each route in each mode; this spec proves the two
 * modes agree, on port fakes only.
 *
 * <p>FR1, FR2, NFR-R4 of add-serve-sandbox-lifecycle.
 */
class ResumeRoutingParitySpec extends Specification implements RunChainFakes {

    private static final TaskState RECORDED = StartStates.at('build')

    @TempDir
    Path tempDir

    // FR1, NFR-R4: one route per record, whatever the execution mode.
    // Scenario: tracker/tracker-take / Every recorded outcome routes alike in host and container mode
    def "#label takes the same route in host and container mode"() {
        when:
        def host = resumeInHost(record)
        def container = resumeInContainer(record)

        then: 'the same tracker effect and the same engine rounds in both modes'
        host == container
        host == [effects: effects, rounds: rounds]

        where:
        label | record || effects | rounds
        'a delivered tip with its finish owed' | null || ['finish'] | 0
        'a park with its tracker write owed' | recordWith(escalated(exhausted()), exhausted(), true) || ['park ESCALATION'] | 0
        'an escalation-kind park' | recordWith(escalated(question()), question(), false) || ['park ESCALATION'] | 0
        'an interrupted visit (no outcome)' | recordWith(null, null, false) || ['finish'] | 1
    }

    private static EscalationReport exhausted() {
        new EscalationReport.AttemptsExhausted(3)
    }

    private static EscalationReport question() {
        new EscalationReport.DecisionNeeded(UntrustedText.agent('which way?'), ConsultOptions.ofGnome([]))
    }

    private static RecordedOutcome escalated(EscalationReport report) {
        new RecordedOutcome.Escalated(report)
    }

    /** The tracker writes a resume made, in order, as {@code finish} / {@code park <reason>}. */
    private Tracker recordingTracker(List<String> effects) {
        Stub(Tracker) {
            fetchTask(_) >> heldByUs()
            collectDecisions(_) >> []
            finish(_, _) >> { effects << 'finish' }
            park(_, _, _) >> { ref, reason, report ->
                effects << "park ${reason}".toString()
            }
            release(_) >> { effects << 'release' }
        }
    }

    /**
     * The lifecycle writer of either medium: its answer is the task run's own over {@code record}
     * at the recorded state, as the lifecycle write gives it (design D17 of model-task-run-aggregate).
     */
    private TaskLifecycleStore lifecycleStore(TaskRecord record) {
        Stub(TaskLifecycleStore) {
            apply(_, _) >> { String id, RunCommand command ->
                RunRepositoryDouble.answer(record.run(RECORDED), id, command)
            }
        }
    }

    private TaskBranchGit branches() {
        Stub(TaskBranchGit) {
            locate(_, _) >> new BranchLocation.Local('refs/heads/gnomish/PROJ-1')
            adopt(_, _, _) >> { Path clone, String taskId, BranchLocation location ->
                new BranchAdoption.AlreadyLocal(taskId)
            }
            classifyShape(_, _) >> new BranchShape.Run(new RunState.InProgress())
            ensureLocalTaskBranch(_, _) >> new BranchAdoption.AlreadyLocal('PROJ-1')
            fenceParkDelivery(_, _) >> new ParkDeliveryVerdict.Delivered()
            readDelivered(_, _) >> new DeliveredRecord.Read(new DeliveredBranchState(
                            new TaskContext('PROJ-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), []), RECORDED))
        }
    }

    private Map resumeInHost(TaskRecord record) {
        def effects = []
        def tracker = recordingTracker(effects)
        def executor = new ScriptedExecutor([completedRound()])
        def worktree = Files.createDirectories(tempDir.resolve('worktrees').resolve('PROJ-1'))
        def store = Stub(TaskStoreGit) {
            taskRepository(_) >> lifecycleStore(record)
            attemptPersistence(_, _, _) >> new InMemoryAttemptPersistence()
            readRecordedState(_, _) >> Optional.of(RECORDED)
            readRecordedTask(_, _) >> Optional.ofNullable(record).map {
                LoadedBranchFixtures.documents(it, RECORDED)
            }
        }
        def worktrees = Stub(TaskWorktreeGit) {
            ensureWorktree(_, _) >> worktree
            salvage(_) >> Stub(WorktreeSalvager)
        }
        def git = new TaskGit(store, branches(), worktrees, HostGitRounds.NONE, resumingBaseRefGit(), new ClaimEpochBook())
        def clone = RegisteredCloneFixture.unregistered(tempDir.resolve('home'), CLONE_DIR)
        def runner = new TakeResumeRunner(slotWiring(assemblyRunning(executor), git, tracker, clone))
        def mechanics = new HostResumeMechanics(runner, git, clone)
        resume(new TakeDispositionResume(mechanics, new TakeDecisionResume(mechanics), git, VirtualTimeRetries.terminalWrite()),
                tracker)
        [effects: effects, rounds: executor.requests.size()]
    }

    private Map resumeInContainer(TaskRecord record) {
        def effects = []
        def tracker = recordingTracker(effects)
        def executor = new ScriptedExecutor([completedRound()])
        def support = Stub(SandboxRunSupport) {
            readRecordedTask() >> {
                if (record == null) {
                    throw new MissingObjectException('no blob at .gnomish-task/task.json')
                }
                LoadedBranchFixtures.documents(record, RECORDED)
            }
            readFinalState() >> RECORDED
            taskRepository() >> lifecycleStore(record)
            persistence() >> new InMemoryAttemptPersistence()
            workspace() >> new FakeWorkspace()
            pieces(_, _) >> new SandboxRunPieces(null, null, null, null, null, null, null, null, null)
            pendingVerification() >> Optional.empty()
        }
        def git = new TaskGit(Stub(TaskStoreGit), branches(), Stub(TaskWorktreeGit), HostGitRounds.NONE,
                resumingBaseRefGit(), new ClaimEpochBook())
        def selector = new SandboxModeSelector(new BindingProperties(null, [:]),
        new SandboxProperties(null, null, null, null, null, false, null, null, null, null, null, null),
        AdapterBindingRegistry.ratified([], BindingTrustTable.firstParty()), {
            -> false
        } as ContainerRuntimeProbe)
        def containerTakeSupport = new ContainerTakeSupport(selector, { cloneDir, taskId, definition, creds ->
            support
        } as ContainerSupportFactory)
        def runner = new TakeContainerResumeRunner(slotWiring(assemblyRunning(executor), git, tracker, CLONE, containerTakeSupport))
        def mechanics = new ContainerResumeMechanics(runner, completingPipeline())
        resume(new TakeDispositionResume(mechanics, new TakeDecisionResume(mechanics), git, VirtualTimeRetries.terminalWrite()),
                tracker)
        [effects: effects, rounds: executor.requests.size()]
    }

    private void resume(TakeDispositionResume chain, Tracker tracker) {
        chain.resumeExisting(takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), new BranchShape.Run(new RunState.InProgress()))
    }
}
