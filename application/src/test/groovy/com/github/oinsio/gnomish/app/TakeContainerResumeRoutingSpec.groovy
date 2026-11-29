package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.port.TrackerWrite
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefGit
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.git.BranchAdoption
import com.github.oinsio.gnomish.app.port.git.DeliveredBranchState
import com.github.oinsio.gnomish.app.port.git.HostGitRounds
import com.github.oinsio.gnomish.app.port.git.ParkDeliveryVerdict
import com.github.oinsio.gnomish.app.port.git.RecordedOutcome
import com.github.oinsio.gnomish.app.port.git.TaskBranchGit
import com.github.oinsio.gnomish.app.port.git.TaskGit
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore
import com.github.oinsio.gnomish.app.port.git.TaskRecord
import com.github.oinsio.gnomish.app.port.git.TaskStoreGit
import com.github.oinsio.gnomish.app.port.git.TaskWorktreeGit
import com.github.oinsio.gnomish.app.port.run.ContainerRuntimeProbe
import com.github.oinsio.gnomish.app.port.run.SandboxRunPieces
import com.github.oinsio.gnomish.app.port.run.SandboxRunSupport
import com.github.oinsio.gnomish.app.port.tracker.HumanReply
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.FakeWorkspace
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedExecutor
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeRetries
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.gitobjects.MissingObjectException
import com.github.oinsio.gnomish.sandbox.AdapterBindingRegistry
import com.github.oinsio.gnomish.sandbox.BindingProperties
import com.github.oinsio.gnomish.sandbox.BindingTrustTable
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.sandbox.Segment
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification


/**
 * FR1, NFR-R4 of add-serve-sandbox-lifecycle: the SHARED resume routing table ({@code
 * TakeDispositionResume}) driven over {@link ContainerResumeMechanics}, on port fakes only — no
 * Docker, no git subprocess, mirroring {@link RunChainFakes}'s discipline. The host twin of this
 * spec is {@code TakeResumeRoutingSpec}; together they are the contract-test pair design D8 puts in
 * place of the two mirrored routing tables that preceded it, so every route is proven in BOTH
 * execution modes. Covers all of them: a delivered-and-cleaned branch reconciled to a deferred
 * finish, an orphaned Escalated and an orphaned Paused park, an interrupted (null-outcome) resume,
 * {@code --discard-work}, and the three escalation-dialog branches.
 *
 * <p>Implements FR1, NFR-R4 of add-serve-sandbox-lifecycle; FR9, FR10, D3, D10 of add-tracker-port
 * and add-claim-heartbeat.
 */
class TakeContainerResumeRoutingSpec extends Specification implements RunChainFakes {

    private static SandboxRunPieces pieces() {
        new SandboxRunPieces(null, null, null, null, null, null, null)
    }

    private TakeDispositionResume disposition(TaskGit git) {
        def containerSupportFactory = { cloneDir, taskId, segments, definition, creds ->
            builtSupport
        } as ContainerSupportFactory
        def containerTakeSupport = new ContainerTakeSupport(new SandboxModeSelector(
                        new BindingProperties(null, [:]),
                        new SandboxProperties(null, null, null, null, null, false, null, null, null, null),
                        AdapterBindingRegistry.ratified([], BindingTrustTable.firstParty()),
                        { -> false } as ContainerRuntimeProbe),
                containerSupportFactory)
        def resumeRunner = new TakeContainerResumeRunner(slotWiring(
                        assemblyRunning(new ScriptedExecutor([completedRound()])), git, tracker, CLONE,
                        containerTakeSupport))
        def mechanics = new ContainerResumeMechanics(
                resumeRunner, [] as List<Segment>, completingPipeline())
        new TakeDispositionResume(mechanics, new TakeDecisionResume(mechanics), git, VirtualTimeRetries.terminalWrite())
    }

    /** {@code definition} with every stage {@code manual}: a pass leaves the task at its gate. */
    private static PipelineDefinition manual(PipelineDefinition definition) {
        new PipelineDefinition(definition.schemaVersion(), definition.defaultLimits(), definition.stages().collect {
            new StageDefinition(it.name(), it.purpose(), it.inputs(), it.outputs(), it.executor(), it.instructionsRef(),
            it.verify(), it.limits(), AdvancementMode.MANUAL)
        })
    }

    SandboxRunSupport builtSupport
    Tracker tracker = Mock(Tracker)

    /** Shared with the host twin's field of the same name; see {@link RunChainFakes#resumingBaseRefGit}. */
    BaseRefGit baseRefGit = resumingBaseRefGit()

    private static TaskContext taskContext(String taskId = 'PROJ-1') {
        new TaskContext(taskId, UntrustedText.tracker('title'), UntrustedText.tracker('body'), [])
    }

    private TaskGit gitWith(TaskBranchGit branches) {
        new TaskGit(Stub(TaskStoreGit), branches, Stub(TaskWorktreeGit),
                HostGitRounds.NONE, baseRefGit, new ClaimEpochBook())
    }

    // FR3 of fix-lifecycle-push: resume start is a touchpoint — once the local branch is reconciled
    // into the clone, origin is reconciled up to it, delivering a push an earlier instance lost.
    def "reconciles the remote at resume start, right after the local branch is ensured"() {
        given:
        def branches = Mock(TaskBranchGit)
        builtSupport = Mock(SandboxRunSupport) {
            readTaskJson() >> {
                throw new MissingObjectException('no blob at .gnomish-task/task.json')
            }
        }
        tracker.fetchTask(_) >> heldByUs()
        branches.readDelivered(CLONE_DIR, 'PROJ-1') >> new DeliveredBranchState(
                taskContext(), TaskState.atStageStart('build'))

        when:
        disposition(gitWith(branches)).resumeExisting(
                takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), new BranchShape.InProgress())

        then:
        1 * branches.ensureLocalTaskBranch(CLONE_DIR, 'PROJ-1') >> new BranchAdoption.AlreadyLocal('PROJ-1')

        then:
        1 * branches.reconcileRemote(CLONE_DIR, 'PROJ-1', 'resume-start')
    }

    // FR1 of add-serve-sandbox-lifecycle, FR10/D10/NFR-C1 of add-claim-heartbeat: the branch tip
    // carries no .gnomish-task/ at all — the Completed cleanup commit stripped it — so the work was
    // delivered while the tracker finish never landed. The deferred finish is posted from the
    // branch's own delivered history with ZERO engine rounds and no environment touched at all.
    // This is the route container mode lacked before the routing table was unified (design D8).
    // Scenario: tracker/tracker-take / A delivered container task with a pending finish reconciles by ref
    def "a delivered-and-cleaned branch posts the deferred finish with zero engine rounds"() {
        given:
        def branches = Mock(TaskBranchGit) {
            ensureLocalTaskBranch(_, _) >> new BranchAdoption.AlreadyLocal('PROJ-1')
            readDelivered(CLONE_DIR, 'PROJ-1') >> new DeliveredBranchState(
                    taskContext(), TaskState.atStageStart('build'))
        }
        builtSupport = Mock(SandboxRunSupport) {
            readTaskJson() >> {
                throw new MissingObjectException('no blob at .gnomish-task/task.json')
            }
        }
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = disposition(gitWith(branches)).resumeExisting(
                takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), new BranchShape.InProgress())

        then: 'the finish is posted from branch history, and no box is reattached or salvaged'
        1 * tracker.finish(REF, _)
        0 * builtSupport.reattachFor(_)
        0 * builtSupport.salvageLeftovers(_)
        0 * builtSupport.readFinalState()
        result instanceof TakeResult.Delivered
    }

    // FR1: only the "cleanup already ran" shape reconciles. Any other bare-object read failure is a
    // genuine fault and must surface rather than be mistaken for a delivered branch.
    def "lets an unrelated bare-object read failure propagate"() {
        given:
        def branches = Mock(TaskBranchGit) {
            ensureLocalTaskBranch(_, _) >> new BranchAdoption.AlreadyLocal('PROJ-1')
        }
        builtSupport = Mock(SandboxRunSupport) {
            readTaskJson() >> {
                throw new IllegalStateException('object store on fire')
            }
        }

        when:
        disposition(gitWith(branches)).resumeExisting(
                takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), new BranchShape.InProgress())

        then:
        def ex = thrown(IllegalStateException)
        ex.message == 'object store on fire'
        0 * tracker.finish(_, _)
    }

    // FR9: outcome null (process died mid-visit) reattaches, salvages, and runs the engine once to
    // a terminal Completed/Delivered result. FR18 of make-checkpoint-gate-durable: the box is
    // prepared by the shared ContainerResumePreparation (its own spec covers the branches) before
    // the drive starts.
    // Scenario: tracker/tracker-take / Takeover salvages from the kept box
    def "an interrupted (null-outcome) resume prepares the box, then finishes on the tracker"() {
        given:
        def branches = Mock(TaskBranchGit) {
            ensureLocalTaskBranch(_, _) >> new BranchAdoption.AlreadyLocal('PROJ-1')
        }
        builtSupport = Mock(SandboxRunSupport) {
            readTaskJson() >> new TaskRecord(taskContext(), 'base', Instant.EPOCH, null, null, false, BasePin.UNPINNED)
            readFinalState() >> TaskState.atStageStart('build')
            persistence() >> new InMemoryAttemptPersistence()
            workspace() >> new FakeWorkspace()
            pieces(_) >> pieces()
            pendingVerification() >> Optional.empty()
        }
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = disposition(gitWith(branches)).resumeExisting(
                takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), new BranchShape.InProgress())

        then:
        1 * branches.requireRefFormat(CLONE_DIR)
        1 * builtSupport.salvageLeftovers('PROJ-1')

        then: 'the first box is made live after the kept boxes are settled (design D20)'
        1 * builtSupport.reattachFor('build')

        then:
        1 * tracker.finish(REF, _)
        result instanceof TakeResult.Delivered
    }

    // FR4, FR11 of make-checkpoint-gate-durable: a tip held at a gate whose park was never recorded
    // is delivered the park it is owed — the Paused outcome recorded factory-side with its marker,
    // the checkpoint park, the receipt — with no box reattached and no round run.
    def "a gate whose park was lost is parked without reattaching or running"() {
        given:
        def gated = new TaskState(new Position.AwaitingApproval('build'), 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none())
        def branches = Mock(TaskBranchGit) {
            ensureLocalTaskBranch(_, _) >> new BranchAdoption.AlreadyLocal('PROJ-1')
        }
        builtSupport = Mock(SandboxRunSupport) {
            readTaskJson() >> new TaskRecord(taskContext(), 'base', Instant.EPOCH, null, null, false, BasePin.UNPINNED)
            readFinalState() >> gated
        }
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = disposition(gitWith(branches)).resumeExisting(
                takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), new BranchShape.AwaitingApproval())

        then:
        1 * builtSupport.recordPark(new TaskOutcome.Paused(gated, 'build'), TrackerWrite.OWED)
        1 * tracker.park(REF, ParkReason.CHECKPOINT, _)
        1 * builtSupport.confirmTerminalWrite()
        0 * builtSupport.reattachFor(_)
        0 * builtSupport.salvageLeftovers(_)
        0 * builtSupport.taskRepository()
        0 * tracker.finish(_, _)
        result instanceof TakeResult.AwaitingHuman
    }

    // FR4 of make-checkpoint-gate-durable: a returned checkpoint is approved over bare objects —
    // the kept box disposed first — before the run continues from the approved position.
    // Scenario: tracker/tracker-take / Returned checkpoint is approved before the run continues
    def "a returned gate is approved before the run continues"() {
        given:
        def gated = new TaskState(new Position.AwaitingApproval('build'), 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none())
        def repository = Mock(TaskLifecycleStore)
        def calls = []
        def branches = Mock(TaskBranchGit) {
            ensureLocalTaskBranch(_, _) >> new BranchAdoption.AlreadyLocal('PROJ-1')
        }
        builtSupport = Mock(SandboxRunSupport) {
            readTaskJson() >> new TaskRecord(
            taskContext(), 'base', Instant.EPOCH, new RecordedOutcome.Paused('build'), null, false, BasePin.UNPINNED)
            readFinalState() >> gated
            taskRepository() >> repository
            persistence() >> new InMemoryAttemptPersistence()
            workspace() >> new FakeWorkspace()
            pieces(_) >> pieces()
            pendingVerification() >> Optional.empty()
        }
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = disposition(gitWith(branches)).resumeExisting(
                takeOrder(heldByUs(), tracker, runOrder(manual(completingPipeline()))), new BranchShape.AwaitingApproval())

        then:
        1 * builtSupport.disposeExistingEnvironment() >> { calls << 'dispose' }
        1 * repository.approveCheckpoint('PROJ-1', new Position.AwaitingApproval('build'), {
            it.position() == new Position.PipelineEnd()
        }) >> { calls << 'approve' }
        1 * tracker.finish(REF, _) >> { calls << 'finish' }
        0 * repository.resumeFrom(*_)
        0 * tracker.park(*_)
        calls == [
            'dispose',
            'approve',
            'finish'
        ]
        result instanceof TakeResult.Delivered
    }

    // NFR-R4: --discard-work disposes the existing environment instead of reattaching/salvaging.
    def "--discard-work disposes the existing environment instead of salvaging"() {
        given:
        def branches = Mock(TaskBranchGit) {
            ensureLocalTaskBranch(_, _) >> new BranchAdoption.AlreadyLocal('PROJ-1')
        }
        builtSupport = Mock(SandboxRunSupport) {
            readTaskJson() >> new TaskRecord(taskContext(), 'base', Instant.EPOCH, null, null, false, BasePin.UNPINNED)
            readFinalState() >> TaskState.atStageStart('build')
            persistence() >> new InMemoryAttemptPersistence()
            workspace() >> new FakeWorkspace()
            pieces(_) >> pieces()
            pendingVerification() >> Optional.empty()
        }
        tracker.fetchTask(_) >> heldByUs()

        when:
        disposition(gitWith(branches)).resumeExisting(
                takeOrder(heldByUs(), tracker, new RunOrder(CLONE_DIR, null, completingPipeline(), true)), new BranchShape.InProgress())

        then:
        1 * builtSupport.disposeExistingEnvironment()
        0 * builtSupport.reattachFor(_)
        0 * builtSupport.salvageLeftovers(_)
    }

    // FR10, D10, NFR-C1 of add-claim-heartbeat: a branch whose park was never confirmed delivered
    // (trackerWritePending) is reconciled with zero engine rounds — no reattach, no salvage.
    def "an orphaned Escalated park is delivered with zero engine rounds"() {
        given:
        def branches = Mock(TaskBranchGit) {
            ensureLocalTaskBranch(_, _) >> new BranchAdoption.AlreadyLocal('PROJ-1')
            // FR4 of fix-lifecycle-push: a deferred park runs the same delivery fence a fresh
            // one does; a sealed verdict has no Spock dummy, so state the delivered case.
            fenceParkDelivery(_, _) >> new ParkDeliveryVerdict.Delivered()
        }
        def report = new EscalationReport.AttemptsExhausted(3)
        builtSupport = Mock(SandboxRunSupport) {
            readTaskJson() >> new TaskRecord(
            taskContext(), 'base', Instant.EPOCH, new RecordedOutcome.Escalated(report), report, true, BasePin.UNPINNED)
            readFinalState() >> TaskState.atStageStart('build')
        }
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = disposition(gitWith(branches)).resumeExisting(
                takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), new BranchShape.InProgress())

        then:
        0 * builtSupport.reattachFor(_)
        0 * builtSupport.salvageLeftovers(_)
        0 * builtSupport.sweepOrphans()
        1 * tracker.park(REF, ParkReason.ESCALATION, _)

        then: 'FR10 of harden-task-branch-contract: the receipt clears the pending marker in-box'
        1 * builtSupport.confirmTerminalWrite()

        and:
        result instanceof TakeResult.AwaitingHuman
    }

    // FR9, FR10, NFR-C1 of harden-task-branch-contract: the container twin of the host
    // CompletedUncleaned route (`TakeResumeShapeTailSpec`). The tip records Completed with its
    // envelope intact — the kill window between the outcome commit and the tracker finish — so the
    // deferred finish is written and the in-box cleanup commit follows it, with no engine round and
    // no environment reattached.
    def "FR9: a CompletedUncleaned tip finishes in-box without re-entering the engine"() {
        given:
        def branches = Mock(TaskBranchGit) {
            ensureLocalTaskBranch(_, _) >> new BranchAdoption.AlreadyLocal('PROJ-1')
            classifyShape(_, 'PROJ-1') >> new BranchShape.CompletedUncleaned()
        }
        def store = Mock(TaskLifecycleStore)
        builtSupport = Mock(SandboxRunSupport) {
            readTaskJson() >> new TaskRecord(
            taskContext(), 'base', Instant.EPOCH, new RecordedOutcome.Completed(), null, false, BasePin.UNPINNED)
            readFinalState() >> TaskState.atStageStart('build')
            taskRepository() >> store
        }
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = disposition(gitWith(branches)).resumeExisting(
                takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), new BranchShape.CompletedUncleaned())

        then: 'the deferred finish is written, and only then is the envelope stripped'
        1 * tracker.finish(REF, _)

        then: 'FR4 of fix-terminal-receipt-convergence: the one delivered cleanup over the support'
        1 * store.finishCleanup('PROJ-1')

        then:
        1 * builtSupport.disposeExistingEnvironment()

        and: 'no paid round, no environment reattached'
        0 * builtSupport.reattachFor(_)
        0 * builtSupport.salvageLeftovers(_)
        result instanceof TakeResult.Delivered
    }

    // FR10, D10, NFR-C1 of add-claim-heartbeat: the Paused twin of the Escalated orphaned-park
    // scenario above — deliverPark's other branch, zero engine rounds either way.
    def "an orphaned Paused park is delivered with zero engine rounds"() {
        given:
        def branches = Mock(TaskBranchGit) {
            ensureLocalTaskBranch(_, _) >> new BranchAdoption.AlreadyLocal('PROJ-1')
            // FR4 of fix-lifecycle-push: a deferred park runs the same delivery fence a fresh
            // one does; a sealed verdict has no Spock dummy, so state the delivered case.
            fenceParkDelivery(_, _) >> new ParkDeliveryVerdict.Delivered()
        }
        builtSupport = Mock(SandboxRunSupport) {
            readTaskJson() >> new TaskRecord(
            taskContext(), 'base', Instant.EPOCH, new RecordedOutcome.Paused('build'), null, true, BasePin.UNPINNED)
            readFinalState() >> TaskState.atStageStart('build')
        }
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = disposition(gitWith(branches)).resumeExisting(
                takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), new BranchShape.InProgress())

        then:
        0 * builtSupport.reattachFor(_)
        0 * builtSupport.salvageLeftovers(_)
        1 * tracker.park(REF, ParkReason.CHECKPOINT, _)
        result instanceof TakeResult.AwaitingHuman
    }

    // FR12, D3: an AttemptsExhausted escalation with no pending human reply resumes on the return
    // alone — the engine runs once, resetting the attempt counter.
    def "an AttemptsExhausted escalation with no pending reply resumes on the return alone"() {
        given:
        def repository = Mock(TaskLifecycleStore)
        def branches = Mock(TaskBranchGit) {
            ensureLocalTaskBranch(_, _) >> new BranchAdoption.AlreadyLocal('PROJ-1')
        }
        def report = new EscalationReport.AttemptsExhausted(3)
        builtSupport = Mock(SandboxRunSupport) {
            readTaskJson() >> new TaskRecord(
            taskContext(), 'base', Instant.EPOCH, new RecordedOutcome.Escalated(report), report, false, BasePin.UNPINNED)
            readFinalState() >> TaskState.atStageStart('build')
            taskRepository() >> repository
            persistence() >> new InMemoryAttemptPersistence()
            workspace() >> new FakeWorkspace()
            pieces(_) >> pieces()
            pendingVerification() >> Optional.empty()
        }
        tracker.collectDecisions(REF) >> []
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = disposition(gitWith(branches)).resumeExisting(
                takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), new BranchShape.InProgress())

        then: 'no reattach/salvage — resumeWithDecision skips the null-outcome salvage step entirely'
        0 * builtSupport.reattachFor(_)
        1 * tracker.finish(REF, _)
        result instanceof TakeResult.Delivered

        and: 'FR7 of make-checkpoint-gate-durable: the reset lands through the resumed write first'
        1 * repository.resumeFrom('PROJ-1', TaskState.atStageStart('build').resetAttempts())
    }

    // FR7, NFR-S2 of add-base-ref-resolution (task 6.4), container twin of the host feature of the
    // same name: the fetched task names a CONFLICTING base designator (unresolvable — reading it
    // could only park), the base-ref fake throws on every fresh-claim read, and the resume chain
    // takes no TrustedBaseContext; the one base read is the re-resolution of the pinned ref name.
    // Scenario: git/git-task-persistence / Resume re-resolves only the pinned ref
    // Scenario: git/base-ref-resolution / Retargeting a pinned task has no effect
    // Scenario: git/base-ref-resolution / A configuration change does not reach a pinned task
    def "FR7: resume re-resolves only the pinned ref — the task's conflicting base designator is never read"() {
        given:
        def resolved = []
        baseRefGit = recordingResumingBaseRefGit(resolved)
        def branches = Mock(TaskBranchGit) {
            ensureLocalTaskBranch(_, _) >> new BranchAdoption.AlreadyLocal('PROJ-1')
        }
        def report = new EscalationReport.AttemptsExhausted(3)
        builtSupport = Mock(SandboxRunSupport) {
            readTaskJson() >> new TaskRecord(
            taskContext(), 'base', Instant.EPOCH, new RecordedOutcome.Escalated(report), report, false,
            new BasePin('release/1.18', BaseRefKind.BRANCH, BaseRule.CONFIGURED_DEFAULT))
            readFinalState() >> TaskState.atStageStart('build')
            taskRepository() >> Mock(TaskLifecycleStore)
            persistence() >> new InMemoryAttemptPersistence()
            workspace() >> new FakeWorkspace()
            pieces(_) >> pieces()
            pendingVerification() >> Optional.empty()
        }
        tracker.collectDecisions(REF) >> []
        tracker.fetchTask(_) >> heldByUsNamingConflictingBase()

        when:
        def result = disposition(gitWith(branches)).resumeExisting(
                takeOrder(heldByUsNamingConflictingBase(), tracker, runOrder(completingPipeline())), new BranchShape.InProgress())

        then:
        0 * tracker.park(*_)
        0 * tracker.release(*_)
        1 * tracker.finish(REF, _)
        result instanceof TakeResult.Delivered

        and: 'the pinned ref name was the only base read; the designator values never reached git'
        resolved == ['release/1.18']
    }

    // FR12: a DecisionNeeded escalation with a fresh human reply is acked, then resumed with it —
    // the reply text is appended as a decision over the container task repository (FR12).
    def "a DecisionNeeded escalation with a pending reply is acknowledged and resumed"() {
        given:
        def branches = Mock(TaskBranchGit) {
            ensureLocalTaskBranch(_, _) >> new BranchAdoption.AlreadyLocal('PROJ-1')
        }
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('which way?'), [])
        def repository = Mock(TaskLifecycleStore)
        builtSupport = Mock(SandboxRunSupport) {
            readTaskJson() >> new TaskRecord(
            taskContext(), 'base', Instant.EPOCH, new RecordedOutcome.Escalated(report), report, false, BasePin.UNPINNED)
            readFinalState() >> TaskState.atStageStart('build')
            persistence() >> new InMemoryAttemptPersistence()
            workspace() >> new FakeWorkspace()
            pieces(_) >> pieces()
            pendingVerification() >> Optional.empty()
            taskRepository() >> repository
        }
        def reply = new HumanReply('go left', Instant.EPOCH)
        tracker.collectDecisions(REF) >> [reply]
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = disposition(gitWith(branches)).resumeExisting(
                takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), new BranchShape.InProgress())

        then: 'FR17, D12 of harden-task-branch-contract: the kept box goes first — its clone could never learn of the decision commit'
        1 * builtSupport.disposeExistingEnvironment()

        then: 'FR12: the decision is durable on the branch before the acknowledge posts'
        1 * repository.appendDecision('PROJ-1', {
            it.body() == 'go left' && it.stage() == 'build'
        }, _)

        then:
        1 * tracker.acknowledgeDecision(REF, inert('go left'))
        1 * tracker.finish(REF, _)
        result instanceof TakeResult.Delivered
    }

    // FR12, FR13: a DecisionNeeded escalation with NO pending reply re-parks, restating the
    // question, instead of resuming (the distinct-from-AttemptsExhausted branch of the same switch).
    // Scenario: tracker/tracker-take / Returned without an answer
    def "a DecisionNeeded escalation with no pending reply re-parks restating the question"() {
        given:
        def branches = Mock(TaskBranchGit) {
            ensureLocalTaskBranch(_, _) >> new BranchAdoption.AlreadyLocal('PROJ-1')
        }
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('which way?'), [])
        builtSupport = Mock(SandboxRunSupport) {
            readTaskJson() >> new TaskRecord(
            taskContext(), 'base', Instant.EPOCH, new RecordedOutcome.Escalated(report), report, false, BasePin.UNPINNED)
            readFinalState() >> TaskState.atStageStart('build')
        }
        tracker.collectDecisions(REF) >> []
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = disposition(gitWith(branches)).resumeExisting(
                takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), new BranchShape.InProgress())

        then:
        1 * tracker.park(REF, ParkReason.ESCALATION, {
            it.contains('which way?')
        })
        0 * tracker.finish(_, _)
        result instanceof TakeResult.AwaitingHuman
    }
}
