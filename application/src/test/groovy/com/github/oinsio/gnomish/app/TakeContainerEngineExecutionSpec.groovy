package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.lease.ClaimLossFlag
import com.github.oinsio.gnomish.app.port.git.BranchAdoption
import com.github.oinsio.gnomish.app.port.git.RevocationLeftovers
import com.github.oinsio.gnomish.app.port.git.SampleBoundaryViolation
import com.github.oinsio.gnomish.app.port.git.TaskBranchGit
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore
import com.github.oinsio.gnomish.app.port.git.TaskStoreGit
import com.github.oinsio.gnomish.app.port.run.SandboxRunPieces
import com.github.oinsio.gnomish.app.port.run.SandboxRunSupport
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.app.take.AbortFuse
import com.github.oinsio.gnomish.app.take.AbortHandler
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.RunState
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.FakeWorkspace
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedExecutor
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeRetries
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ConfigError
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR1 of add-serve-sandbox-lifecycle: {@link TakeContainerEngineExecution} settles the D19
 * terminal boundary itself (unlike {@link ContainerTerminalDrive}, which leans on {@code
 * RunnerOutcomeLoop}'s dialog-driven looping) — asserts, per {@link
 * com.github.oinsio.gnomish.domain.engine.TaskOutcome} category, which of {@link
 * SandboxRunSupport#completeAndDispose}/{@link SandboxRunSupport#recordAborted}/{@link
 * SandboxRunSupport#keepStopped} is called, and that a round-boundary revocation short-circuits
 * the terminal boundary entirely in favor of {@link SandboxRunSupport#revocationSalvageAndPush}.
 *
 * <p>Implements FR1 of add-serve-sandbox-lifecycle; FR9, FR12, FR13, FR15, FR18, D2, D3, D19 of
 * add-tracker-port and add-sandbox-core.
 */
class TakeContainerEngineExecutionSpec extends Specification implements RunChainFakes {

    private static final BranchAdoption.AlreadyLocal BRANCH = new BranchAdoption.AlreadyLocal('PROJ-1')

    private static ExecutionResult decisionRound(String taskId = 'PROJ-1') {
        ExecutionResult.decisionNeeded(
                UntrustedText.agent('which way?'), [], ExecutorUsage.none(), new ToolTrace(new AttemptKey(taskId, 'build', 0), []), [])
    }

    private static PipelineDefinition manualCheckpointPipeline() {
        def stage = new StageDefinition('build', 'purpose', [], [],
        new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [
            VerifyChecks.builtin('files_exist', [:])
        ],
        new AutonomyLimits(1), AdvancementMode.MANUAL)
        new PipelineDefinition('1', new AutonomyLimits(3), [stage])
    }

    private TakeContainerEngineExecution execution(RunAssembly assembly, Tracker tracker) {
        execution(assembly, tracker, Stub(TaskBranchGit))
    }

    private TakeContainerEngineExecution execution(RunAssembly assembly, Tracker tracker, TaskBranchGit branches) {
        new TakeContainerEngineExecution(
                assembly,
                branches,
                Stub(TaskStoreGit),
                new TakeOutcomeDispatch(VirtualTimeRetries.terminalWrite(), new AbortFuse(new AbortHandler(tracker, FIXED_CLOCK), 3), RecordedHistoryFixtures.none()),
                [], new ClaimLossFlag(), new ClaimEpochBook(), OpenedLaws.of(LawBinding.atRevision(CLONE_DIR, GitObjects.HEAD)))
    }

    // FR18, D19: a fresh Completed outcome disposes the environment and finishes the tracker for
    // real — never keepStopped/recordAborted.
    def "a Completed outcome disposes the environment and finishes the tracker"() {
        given:
        def tracker = Mock(Tracker)
        tracker.fetchTask(_) >> heldByUs()
        def store = Mock(TaskLifecycleStore)
        def support = Mock(SandboxRunSupport) {
            persistence() >> new InMemoryAttemptPersistence()
            workspace() >> new FakeWorkspace()
            pieces(_, _) >> new SandboxRunPieces(null, null, null, null, null, null, null, null, null)
            taskRepository() >> store
        }
        def branches = Stub(TaskBranchGit) {
            classifyShape(_, 'PROJ-1') >> new BranchShape.Run(new RunState.CompletedUncleaned())
        }

        when:
        def result = execution(assemblyRunning(new ScriptedExecutor([completedRound()])), tracker, branches).run(
        takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), support, BRANCH, trackerContext(), trackerState(), null)

        then:
        // NFR-P1 of add-serve-sandbox-lifecycle: the sweep never runs on the claim (slot) path —
        // `take` sweeps once at startup with a real liveness verdict and `serve` on its own tick,
        // so a third, verdict-less pass here would only ever touch another session's manual
        // objects, outside the daemon's ledger, while a slot waits on it.
        0 * support.sweepOrphans()
        1 * support.completeAndDispose(_)
        0 * support.keepStopped()
        0 * support.recordAborted(_)
        0 * support.revocationSalvageAndPush(_)
        1 * tracker.finish(REF, _)

        then: 'FR4 of fix-terminal-receipt-convergence: behind the finish, the one delivered cleanup over the support'
        1 * store.finishCleanup('PROJ-1')

        then:
        1 * support.disposeExistingEnvironment()
        result instanceof TakeResult.Delivered
    }

    // FR13, D12, D19: a fresh Escalated outcome (a gnome-initiated decision) keeps the environment
    // stopped and parks the tracker for real with ESCALATION.
    // Scenario: serve/factory-serve / Slot end leaves a kept environment
    def "an Escalated outcome keeps the environment stopped and parks the tracker"() {
        given:
        def tracker = Mock(Tracker)
        tracker.fetchTask(_) >> heldByUs()
        def support = Mock(SandboxRunSupport) {
            persistence() >> new InMemoryAttemptPersistence()
            workspace() >> new FakeWorkspace()
            pieces(_, _) >> new SandboxRunPieces(null, null, null, null, null, null, null, null, null)
        }

        when:
        def result = execution(assemblyRunning(new ScriptedExecutor([decisionRound()])), tracker).run(
        takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), support, BRANCH, trackerContext(), trackerState(), null)

        then:
        1 * support.keepStopped()
        0 * support.completeAndDispose(_)
        0 * support.recordAborted(_)

        and: 'FR10, D12 of harden-task-branch-contract: the park is recorded on the branch BEFORE the tracker write'
        1 * support.recordPark({
            it instanceof TaskOutcome.Escalated
        }, TrackerWrite.OWED)

        then: 'and only then does the effect go out, followed by its receipt'
        1 * tracker.park(REF, ParkReason.ESCALATION, _)

        then:
        1 * support.confirmTerminalWrite()
        result instanceof TakeResult.AwaitingHuman
        (result as TakeResult.AwaitingHuman).reason() == ParkReason.ESCALATION
    }

    // FR4, FR13, UX1 of define-executor-contract (design D5, as revised 2026-10-31): a law the
    // describe preflight could not describe parks the task as an invalid law does — before any
    // assembly, so no round runs — with the box kept stopped as every park keeps it.
    def "a law the describe preflight refuses parks the task INFRA before any assembly, the box kept stopped"() {
        given:
        def tracker = Mock(Tracker)
        def support = Mock(SandboxRunSupport)
        def error = new ConfigError('config.yaml', 'executors.acme.program', "executor 'acme' cannot be described (configuration error): describe exited 3")
        def mediums = []
        def refusing = [
            describe: { order, medium, credentials, binding ->
                mediums << medium
                new LawDescription.Refused([error])
            },
        ] as RunAssembly

        when:
        def result = execution(refusing, tracker).run(
                takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), support, BRANCH, trackerContext(), trackerState(), null)

        then: 'described in the box of the stage the run starts in'
        mediums == [
            new DescribeMedium.Box(support, trackerState().position().name())
        ]

        and:
        1 * support.keepStopped()
        1 * tracker.park(REF, ParkReason.INFRA, {
            it.contains("executor 'acme' cannot be described (configuration error)")
        })
        0 * support.pieces(_, _)
        0 * support.recordPark(*_)
        0 * tracker.recordAbort(*_)
        result instanceof TakeResult.AwaitingHuman
        (result as TakeResult.AwaitingHuman).reason() == ParkReason.INFRA
        (result as TakeResult.AwaitingHuman).finalState() == trackerState()
    }

    // FR13, FR18, D12, D19: a fresh Paused (manual checkpoint) outcome keeps the environment
    // stopped and parks the tracker for real with CHECKPOINT.
    // Scenario: serve/factory-serve / Slot end leaves a kept environment
    def "a Paused checkpoint outcome keeps the environment stopped and parks the tracker"() {
        given:
        def tracker = Mock(Tracker)
        tracker.fetchTask(_) >> heldByUs()
        def support = Mock(SandboxRunSupport) {
            persistence() >> new InMemoryAttemptPersistence()
            workspace() >> new FakeWorkspace()
            pieces(_, _) >> new SandboxRunPieces(null, null, null, null, null, null, null, null, null)
        }

        when:
        def result = execution(assemblyRunning(new ScriptedExecutor([completedRound()])), tracker).run(
        takeOrder(heldByUs(), tracker, runOrder(manualCheckpointPipeline())), support, BRANCH, trackerContext(), trackerState(), null)

        then:
        1 * support.keepStopped()
        0 * support.completeAndDispose(_)

        and: 'FR10, D12 of harden-task-branch-contract: a checkpoint park is recorded on the branch too'
        1 * support.recordPark({
            it instanceof TaskOutcome.Paused
        }, TrackerWrite.OWED)

        then:
        1 * tracker.park(REF, ParkReason.CHECKPOINT, _)

        then:
        1 * support.confirmTerminalWrite()
        result instanceof TakeResult.AwaitingHuman
        (result as TakeResult.AwaitingHuman).reason() == ParkReason.CHECKPOINT
    }

    // FR14, D19: a broken round durability write is caught by the engine's own attempt journal and
    // surfaces as Aborted — the environment is recorded aborted AND kept stopped as evidence.
    def "an Aborted outcome records the abort and keeps the environment stopped"() {
        given:
        def tracker = Mock(Tracker)
        tracker.fetchTask(_) >> heldByUs()
        def support = Mock(SandboxRunSupport) {
            persistence() >> new InMemoryAttemptPersistence(failOnCall: 1)
            workspace() >> new FakeWorkspace()
            pieces(_, _) >> new SandboxRunPieces(null, null, null, null, null, null, null, null, null)
        }

        when:
        def result = execution(assemblyRunning(new ScriptedExecutor([completedRound()])), tracker).run(
        takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), support, BRANCH, trackerContext(), trackerState(), null)

        then:
        1 * support.recordAborted(_)
        1 * support.keepStopped()
        0 * support.completeAndDispose(_)
        0 * support.revocationSalvageAndPush(_)

        and: 'below the abort fuse the run is Aborted for retry, never parked as an infra escalation'
        result instanceof TakeResult.Aborted
        !(result instanceof TakeResult.AwaitingHuman)
    }

    // FR15, D2, D3: a round-boundary "no longer ours" check short-circuits the terminal boundary
    // entirely — salvage+push, a tracker note, and release, never dispose/keep/abort.
    // Scenario: tracker/tracker-take / Revocation is a runner result, not an engine outcome
    def "a revoked claim salvages and pushes instead of settling any terminal boundary"() {
        given:
        def tracker = Mock(Tracker)
        // The round-boundary check inside RevocationCheckingAttemptPersistence reads this after
        // its delegate's persist succeeds: Gone means "no longer ours" — a revocation, not Aborted.
        tracker.fetchTask(_) >> trackerTask(new TrackerTaskState.Gone())
        def support = Mock(SandboxRunSupport) {
            persistence() >> new InMemoryAttemptPersistence()
            workspace() >> new FakeWorkspace()
            pieces(_, _) >> new SandboxRunPieces(null, null, null, null, null, null, null, null, null)
        }

        when:
        def result = execution(assemblyRunning(new ScriptedExecutor([completedRound()])), tracker).run(
        takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), support, BRANCH, trackerContext(), trackerState(), null)

        then:
        1 * support.revocationSalvageAndPush('PROJ-1') >> new RevocationLeftovers.Salvaged()
        0 * support.completeAndDispose(_)
        0 * support.keepStopped()
        0 * support.recordAborted(_)
        1 * tracker.postNote(REF, _)
        1 * tracker.release(REF)
        result instanceof TakeResult.Revoked
    }

    // FR23 of harden-verification-integrity (design D28 rule 4, the revocation-stop exception): the
    //     salvage of a stop whose claim is already lost meets content that breaks the gnome range rule.
    //     The support answers the refusal; the stop posts its one note naming the violation and
    //     releases, writes no park and no abort record, and leaves the box for the next holder's resume.
    // Scenario: git/git-task-persistence / A violation at a revocation stop writes no park
    def "FR23: a revocation stop whose salvage the gnome range rule refused posts one note and releases, nothing else"() {
        given:
        def tracker = Mock(Tracker)
        def support = Mock(SandboxRunSupport) {
            persistence() >> new InMemoryAttemptPersistence()
            workspace() >> new FakeWorkspace()
            pieces(_, _) >> new SandboxRunPieces(null, null, null, null, null, null, null, null, null)
        }
        def violation = SampleBoundaryViolation.mergeFromOrigin('PROJ-1', 'c0ffee')

        when:
        def result = execution(assemblyRunning(new ScriptedExecutor([completedRound()])), tracker).run(
        takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), support, BRANCH, trackerContext(), trackerState(), null)

        then: "the round's own boundary check: its progress write, then the read that finds the claim gone"
        _ * tracker.recordProgress(_)
        _ * tracker.fetchTask(_) >> trackerTask(new TrackerTaskState.Gone())

        then: 'the salvage answers the refusal'
        1 * support.revocationSalvageAndPush('PROJ-1') >> new RevocationLeftovers.Refused(violation.reason())

        then: 'the stop writes one note naming the violation, then one release, and nothing else'
        1 * tracker.postNote(REF, { String note ->
            note.contains('has a second parent') && note.contains('Nothing landed')
        })

        then:
        1 * tracker.release(REF)
        0 * tracker._

        and: 'the box is neither stopped nor disposed by the stop, and no abort is recorded'
        0 * support.keepStopped()
        0 * support.completeAndDispose(_)
        0 * support.disposeExistingEnvironment()
        0 * support.recordAborted(_)
        0 * support.recordPark(*_)

        and:
        result instanceof TakeResult.Revoked
        (result as TakeResult.Revoked).note().contains('has a second parent')
    }

    private static TaskContext trackerContext(String taskId = 'PROJ-1') {
        new TaskContext(taskId, UntrustedText.tracker('title'), UntrustedText.tracker('body'), [])
    }

    private static TaskState trackerState() {
        StartStates.at('build')
    }
}
