package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefGit
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.git.BranchAdoption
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
import com.github.oinsio.gnomish.app.port.run.ContainerRuntimeProbe
import com.github.oinsio.gnomish.app.port.run.SandboxRunPieces
import com.github.oinsio.gnomish.app.port.run.SandboxRunSupport
import com.github.oinsio.gnomish.app.port.tracker.HumanReply
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunChange
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.RunState
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.FakeWorkspace
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedExecutor
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeRetries
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.gitobjects.MissingObjectException
import com.github.oinsio.gnomish.sandbox.AdapterBindingRegistry
import com.github.oinsio.gnomish.sandbox.BindingProperties
import com.github.oinsio.gnomish.sandbox.BindingTrustTable
import com.github.oinsio.gnomish.sandbox.SandboxProperties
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
        new SandboxRunPieces(null, null, null, null, null, null, null, null, null)
    }

    private TakeDispositionResume disposition(TaskGit git) {
        def containerSupportFactory = { cloneDir, taskId, definition, creds ->
            builtSupport
        } as ContainerSupportFactory
        def containerTakeSupport = new ContainerTakeSupport(new SandboxModeSelector(
                        new BindingProperties(null, [:]),
                        new SandboxProperties(null, null, null, null, null, false, null, null, null, null, null, null),
                        AdapterBindingRegistry.ratified([], BindingTrustTable.firstParty()),
                        { -> false } as ContainerRuntimeProbe),
                containerSupportFactory)
        def resumeRunner = new TakeContainerResumeRunner(slotWiring(
                        assemblyRunning(new ScriptedExecutor([completedRound()])), git, tracker, CLONE,
                        containerTakeSupport))
        def mechanics = new ContainerResumeMechanics(
                resumeRunner, completingPipeline())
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
            readRecordedTask() >> {
                throw new MissingObjectException('no blob at .gnomish-task/task.json')
            }
        }
        tracker.fetchTask(_) >> heldByUs()
        branches.readDelivered(CLONE_DIR, 'PROJ-1') >> new DeliveredRecord.Read(new DeliveredBranchState(
                        taskContext(), StartStates.at('build')))

        when:
        disposition(gitWith(branches)).resumeExisting(
                takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), new BranchShape.Run(new RunState.InProgress()))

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
            readDelivered(CLONE_DIR, 'PROJ-1') >> new DeliveredRecord.Read(new DeliveredBranchState(
                            taskContext(), StartStates.at('build')))
        }
        builtSupport = Mock(SandboxRunSupport) {
            readRecordedTask() >> {
                throw new MissingObjectException('no blob at .gnomish-task/task.json')
            }
        }
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = disposition(gitWith(branches)).resumeExisting(
                takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), new BranchShape.Run(new RunState.InProgress()))

        then: 'the finish is posted from branch history, and no box is reattached or salvaged'
        1 * tracker.finish(REF, _)
        0 * builtSupport.firstBox(_)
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
            readRecordedTask() >> {
                throw new IllegalStateException('object store on fire')
            }
        }

        when:
        disposition(gitWith(branches)).resumeExisting(
                takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), new BranchShape.Run(new RunState.InProgress()))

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
            readRecordedTask() >> LoadedBranchFixtures.documents(new TaskRecord(taskContext(), 'base', Instant.EPOCH, null, null, false, BasePin.UNPINNED, []), StartStates.at('build'))
            readFinalState() >> StartStates.at('build')
            persistence() >> new InMemoryAttemptPersistence()
            workspace() >> new FakeWorkspace()
            pieces(_, _) >> pieces()
            pendingVerification() >> Optional.empty()
        }
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = disposition(gitWith(branches)).resumeExisting(
                takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), new BranchShape.Run(new RunState.InProgress()))

        then:
        1 * branches.requireRefFormat(CLONE_DIR)
        1 * builtSupport.salvageLeftovers('PROJ-1')
        0 * builtSupport.firstBox(_)

        then:
        1 * tracker.finish(REF, _)
        result instanceof TakeResult.Delivered
    }

    // FR4, FR11 of make-checkpoint-gate-durable: a tip held at a gate whose park was never recorded
    // is delivered the park it is owed — the Paused outcome recorded factory-side with its marker,
    // the checkpoint park, the receipt — with no box reattached and no round run.
    def "a gate whose park was lost is parked without reattaching or running"() {
        given:
        def gated = StartStates.inFirstVisit(new Position.AwaitingApproval('build'), 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none())
        def branches = Mock(TaskBranchGit) {
            ensureLocalTaskBranch(_, _) >> new BranchAdoption.AlreadyLocal('PROJ-1')
        }
        builtSupport = Mock(SandboxRunSupport) {
            readRecordedTask() >> LoadedBranchFixtures.documents(new TaskRecord(taskContext(), 'base', Instant.EPOCH, null, null, false, BasePin.UNPINNED, []), gated)
            readFinalState() >> gated
        }
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = disposition(gitWith(branches)).resumeExisting(
                takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), new BranchShape.Run(new RunState.AwaitingApproval()))

        then:
        1 * builtSupport.recordPark(new TaskOutcome.Paused(gated, taskContext(), 'build'), TrackerWrite.OWED)
        1 * tracker.park(REF, ParkReason.CHECKPOINT, _)
        1 * builtSupport.confirmTerminalWrite()
        0 * builtSupport.firstBox(_)
        0 * builtSupport.salvageLeftovers(_)
        0 * builtSupport.taskRepository()
        0 * tracker.finish(_, _)
        result instanceof TakeResult.AwaitingHuman
    }

    // FR4 of make-checkpoint-gate-durable: a returned checkpoint is approved over bare objects
    // before the run continues from the approved position. FR17 of model-task-run-aggregate (design
    // D20): the kept box is settled after the approval commit; at the last gate the approval is
    // past the pipeline's end, so the box is removed with no salvage before the task completes.
    // Scenario: tracker/tracker-take / Returned checkpoint is approved before the run continues
    // Scenario: sandbox/execution-environment / An approval of the last gate removes the kept box
    def "a returned gate is approved before the run continues, and the kept box is removed after the approval"() {
        given:
        def gated = StartStates.inFirstVisit(new Position.AwaitingApproval('build'), 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none())
        def repository = Mock(TaskLifecycleStore)
        def calls = []
        def branches = Mock(TaskBranchGit) {
            ensureLocalTaskBranch(_, _) >> new BranchAdoption.AlreadyLocal('PROJ-1')
        }
        builtSupport = Mock(SandboxRunSupport) {
            readRecordedTask() >> LoadedBranchFixtures.documents(new TaskRecord(
                    taskContext(), 'base', Instant.EPOCH, new RecordedOutcome.Paused('build'), null, false, BasePin.UNPINNED, []), gated)
            readFinalState() >> gated
            taskRepository() >> repository
            persistence() >> new InMemoryAttemptPersistence()
            workspace() >> new FakeWorkspace()
            pieces(_, _) >> pieces()
            pendingVerification() >> Optional.empty()
        }
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = disposition(gitWith(branches)).resumeExisting(
                takeOrder(heldByUs(), tracker, runOrder(manual(completingPipeline()))), new BranchShape.Run(new RunState.AwaitingApproval()))

        then:
        1 * tracker.collectDecisions(REF) >> []
        1 * builtSupport.disposeExistingEnvironment() >> { calls << 'dispose' }
        1 * repository.apply('PROJ-1', {
            it instanceof RunCommand.Approve && it.gate() == new Position.AwaitingApproval('build')
        }) >> { String id, RunCommand command ->
            calls << 'approve'
            def answer = RunRepositoryDouble.answer(builtSupport.readRecordedTask().record().run(gated), id, command)
            assert (answer as RunChange.Applied).run().state().position() == new Position.PipelineEnd()
            answer
        }
        1 * tracker.finish(REF, _) >> { calls << 'finish' }
        0 * repository.apply(_, {
            !(it instanceof RunCommand.Approve)
        })
        0 * tracker.park(*_)
        0 * builtSupport.salvageLeftovers(_)
        calls == [
            'approve',
            'dispose',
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
            readRecordedTask() >> LoadedBranchFixtures.documents(new TaskRecord(taskContext(), 'base', Instant.EPOCH, null, null, false, BasePin.UNPINNED, []), StartStates.at('build'))
            readFinalState() >> StartStates.at('build')
            persistence() >> new InMemoryAttemptPersistence()
            workspace() >> new FakeWorkspace()
            pieces(_, _) >> pieces()
            pendingVerification() >> Optional.empty()
        }
        tracker.fetchTask(_) >> heldByUs()

        when:
        disposition(gitWith(branches)).resumeExisting(
                takeOrder(heldByUs(), tracker, new RunOrder(CLONE_DIR, null, completingPipeline(), true)), new BranchShape.Run(new RunState.InProgress()))

        then:
        1 * builtSupport.disposeExistingEnvironment()
        0 * builtSupport.firstBox(_)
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
            readRecordedTask() >> LoadedBranchFixtures.documents(new TaskRecord(
                    taskContext(), 'base', Instant.EPOCH, new RecordedOutcome.Escalated(report), report, true, BasePin.UNPINNED, []), StartStates.at('build'))
            readFinalState() >> StartStates.at('build')
        }
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = disposition(gitWith(branches)).resumeExisting(
                takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), new BranchShape.Run(new RunState.InProgress()))

        then:
        0 * builtSupport.firstBox(_)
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
            classifyShape(_, 'PROJ-1') >> new BranchShape.Run(new RunState.CompletedUncleaned())
        }
        def store = Mock(TaskLifecycleStore)
        builtSupport = Mock(SandboxRunSupport) {
            readRecordedTask() >> LoadedBranchFixtures.documents(new TaskRecord(
                    taskContext(), 'base', Instant.EPOCH, new RecordedOutcome.Completed(), null, false, BasePin.UNPINNED, []), StartStates.at('build'))
            readFinalState() >> StartStates.at('build')
            taskRepository() >> store
        }
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = disposition(gitWith(branches)).resumeExisting(
                takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), new BranchShape.Run(new RunState.CompletedUncleaned()))

        then: 'the deferred finish is written, and only then is the envelope stripped'
        1 * tracker.finish(REF, _)

        then: 'FR4 of fix-terminal-receipt-convergence: the one delivered cleanup over the support'
        1 * store.finishCleanup('PROJ-1')

        then:
        1 * builtSupport.disposeExistingEnvironment()

        and: 'no paid round, no environment reattached'
        0 * builtSupport.firstBox(_)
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
            readRecordedTask() >> LoadedBranchFixtures.documents(new TaskRecord(
                    taskContext(), 'base', Instant.EPOCH, new RecordedOutcome.Paused('build'), null, true, BasePin.UNPINNED, []), StartStates.at('build'))
            readFinalState() >> StartStates.at('build')
        }
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = disposition(gitWith(branches)).resumeExisting(
                takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), new BranchShape.Run(new RunState.InProgress()))

        then:
        0 * builtSupport.firstBox(_)
        0 * builtSupport.salvageLeftovers(_)
        1 * tracker.park(REF, ParkReason.CHECKPOINT, _)
        result instanceof TakeResult.AwaitingHuman
    }

    // FR12, D3: an AttemptsExhausted escalation with no pending human reply resumes on the return
    // alone — the engine runs once, resetting the attempt counter.
    // Scenario: sandbox/execution-environment / A continued task settles its kept box before its first round
    def "an AttemptsExhausted escalation with no pending reply resumes on the return alone"() {
        given:
        def repository = Mock(TaskLifecycleStore)
        def branches = Mock(TaskBranchGit) {
            ensureLocalTaskBranch(_, _) >> new BranchAdoption.AlreadyLocal('PROJ-1')
        }
        def report = new EscalationReport.AttemptsExhausted(3)
        def record = new TaskRecord(
                taskContext(), 'base', Instant.EPOCH, new RecordedOutcome.Escalated(report), report, false, BasePin.UNPINNED, [])
        RunChange answer = null
        builtSupport = Mock(SandboxRunSupport) {
            readRecordedTask() >> LoadedBranchFixtures.documents(record, StartStates.at('build'))
            readFinalState() >> StartStates.at('build')
            taskRepository() >> repository
            persistence() >> new InMemoryAttemptPersistence()
            workspace() >> new FakeWorkspace()
            pieces(_, _) >> pieces()
            pendingVerification() >> Optional.empty()
        }
        tracker.collectDecisions(REF) >> []
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = disposition(gitWith(branches)).resumeExisting(
                takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), new BranchShape.Run(new RunState.InProgress()))

        then: 'FR7 of make-checkpoint-gate-durable: the reset lands through the resumed write first'
        1 * repository.apply('PROJ-1', new RunCommand.ReturnWithoutReply()) >> { String id, RunCommand command ->
            answer = RunRepositoryDouble.answer(record.run(StartStates.at('build')), id, command)
        }
        (answer as RunChange.Applied).run().state() == StartStates.at('build').resumed()

        then: 'D20 of model-task-run-aggregate: the kept box is settled after it, and no first box is asked for'
        1 * builtSupport.salvageLeftovers('PROJ-1')
        0 * builtSupport.disposeExistingEnvironment()
        0 * builtSupport.firstBox(_)

        then:
        1 * tracker.finish(REF, _)
        result instanceof TakeResult.Delivered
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
        def record = new TaskRecord(
                taskContext(), 'base', Instant.EPOCH, new RecordedOutcome.Escalated(report), report, false,
                new BasePin('release/1.18', BaseRefKind.BRANCH, BaseRule.CONFIGURED_DEFAULT), [])
        builtSupport = Mock(SandboxRunSupport) {
            readRecordedTask() >> LoadedBranchFixtures.documents(record, StartStates.at('build'))
            readFinalState() >> StartStates.at('build')
            taskRepository() >> Stub(TaskLifecycleStore) {
                apply(_, _) >> { String id, RunCommand command ->
                    RunRepositoryDouble.answer(record.run(StartStates.at('build')), id, command)
                }
            }
            persistence() >> new InMemoryAttemptPersistence()
            workspace() >> new FakeWorkspace()
            pieces(_, _) >> pieces()
            pendingVerification() >> Optional.empty()
        }
        tracker.collectDecisions(REF) >> []
        tracker.fetchTask(_) >> heldByUsNamingConflictingBase()

        when:
        def result = disposition(gitWith(branches)).resumeExisting(
                takeOrder(heldByUsNamingConflictingBase(), tracker, runOrder(completingPipeline())), new BranchShape.Run(new RunState.InProgress()))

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
    // Scenario: sandbox/execution-environment / A continued task settles its kept box before its first round
    def "a DecisionNeeded escalation with a pending reply is acknowledged and resumed"() {
        given:
        def branches = Mock(TaskBranchGit) {
            ensureLocalTaskBranch(_, _) >> new BranchAdoption.AlreadyLocal('PROJ-1')
        }
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('which way?'), ConsultOptions.ofGnome([]))
        def repository = Mock(TaskLifecycleStore)
        def record = new TaskRecord(
                taskContext(), 'base', Instant.EPOCH, new RecordedOutcome.Escalated(report), report, false, BasePin.UNPINNED, [])
        builtSupport = Mock(SandboxRunSupport) {
            readRecordedTask() >> LoadedBranchFixtures.documents(record, StartStates.at('build'))
            readFinalState() >> StartStates.at('build')
            persistence() >> new InMemoryAttemptPersistence()
            workspace() >> new FakeWorkspace()
            pieces(_, _) >> pieces()
            pendingVerification() >> Optional.empty()
            taskRepository() >> repository
        }
        def reply = new HumanReply('go left', Instant.EPOCH)
        tracker.collectDecisions(REF) >> [reply]
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = disposition(gitWith(branches)).resumeExisting(
                takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), new BranchShape.Run(new RunState.InProgress()))

        then: 'FR12: the decision is durable on the branch before the acknowledge posts'
        1 * repository.apply('PROJ-1', {
            it instanceof RunCommand.ReturnWithReply && it.answer().decision().body() == 'go left' && it.answer().decision().stage() == 'build'
        }) >> { String id, RunCommand command ->
            RunRepositoryDouble.answer(record.run(StartStates.at('build')), id, command)
        }

        then:
        1 * tracker.acknowledgeDecision(REF, inert('go left'))

        then: 'D20 of model-task-run-aggregate: the kept box is settled after the decision commit, before the round'
        1 * builtSupport.salvageLeftovers('PROJ-1')
        0 * builtSupport.disposeExistingEnvironment()

        then:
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
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('which way?'), ConsultOptions.ofGnome([]))
        def record = new TaskRecord(
                taskContext(), 'base', Instant.EPOCH, new RecordedOutcome.Escalated(report), report, false, BasePin.UNPINNED, [])
        builtSupport = Mock(SandboxRunSupport) {
            readRecordedTask() >> LoadedBranchFixtures.documents(record, StartStates.at('build'))
            readFinalState() >> StartStates.at('build')
            taskRepository() >> Stub(TaskLifecycleStore) {
                apply(_, _) >> { String id, RunCommand command ->
                    RunRepositoryDouble.answer(record.run(StartStates.at('build')), id, command)
                }
            }
        }
        tracker.collectDecisions(REF) >> []
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = disposition(gitWith(branches)).resumeExisting(
                takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), new BranchShape.Run(new RunState.InProgress()))

        then:
        1 * tracker.park(REF, ParkReason.ESCALATION, {
            it.contains('which way?')
        })
        0 * tracker.finish(_, _)
        result instanceof TakeResult.AwaitingHuman
    }

    // FR17 of model-task-run-aggregate (design D17 as amended, D20): the bare return of a question is
    //     asked of the write, whose task run answers that the question is still asked. That answer
    //     lands no commit and has no continuation, so nothing settles or disposes the kept box: it is
    //     still there, its guard unread, for the operator to inspect.
    // Scenario: sandbox/execution-environment / A return that changes nothing keeps the box
    def "a question returned with no reply is parked again, lands no commit and keeps the box"() {
        given:
        def repository = Mock(TaskLifecycleStore)
        def branches = Mock(TaskBranchGit) {
            ensureLocalTaskBranch(_, _) >> new BranchAdoption.AlreadyLocal('PROJ-1')
        }
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('which way?'), ConsultOptions.ofGnome([]))
        def record = new TaskRecord(
                taskContext(), 'base', Instant.EPOCH, new RecordedOutcome.Escalated(report), report, false, BasePin.UNPINNED, [])
        RunChange answer = null
        builtSupport = Mock(SandboxRunSupport) {
            readRecordedTask() >> LoadedBranchFixtures.documents(record, StartStates.at('build'))
            readFinalState() >> StartStates.at('build')
            taskRepository() >> repository
        }
        tracker.collectDecisions(REF) >> []
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = disposition(gitWith(branches)).resumeExisting(
                takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), new BranchShape.Run(new RunState.InProgress()))

        then: 'the return is asked of the write, and the task run still asks its question'
        1 * repository.apply('PROJ-1', new RunCommand.ReturnWithoutReply()) >> { String id, RunCommand command ->
            answer = RunRepositoryDouble.answer(record.run(StartStates.at('build')), id, command)
        }
        answer == new RunChange.StillAsked(report as EscalationReport.DecisionNeeded)

        and: 'no commit lands: no other write of the lifecycle store'
        0 * repository._

        and: 'the task is parked again with its question'
        1 * tracker.park(REF, ParkReason.ESCALATION, {
            it.contains('which way?')
        })
        0 * tracker.finish(_, _)
        result instanceof TakeResult.AwaitingHuman

        and: 'the kept box is still present, guard included: nothing read, salvaged, released or disposed'
        0 * builtSupport.salvageLeftovers(_)
        0 * builtSupport.releaseLeftovers()
        0 * builtSupport.disposeExistingEnvironment()
        0 * builtSupport.completeAndDispose(_)
        0 * builtSupport.keepStopped()
        0 * builtSupport.sweepOrphans()
        0 * builtSupport.firstBox(_)
        0 * builtSupport.pendingVerification()
    }
}
