package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.branch.BranchQuarantineException
import com.github.oinsio.gnomish.app.lease.ClaimBeat
import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.lease.ClaimLossFlag
import com.github.oinsio.gnomish.app.port.git.BaseRefGit
import com.github.oinsio.gnomish.app.port.git.BranchAdoption
import com.github.oinsio.gnomish.app.port.git.BranchLocation
import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException
import com.github.oinsio.gnomish.app.port.git.DeliveredBranchState
import com.github.oinsio.gnomish.app.port.git.DeliveredRecord
import com.github.oinsio.gnomish.app.port.git.HostGitRounds
import com.github.oinsio.gnomish.app.port.git.ParkDeliveryVerdict
import com.github.oinsio.gnomish.app.port.git.RecordedTask
import com.github.oinsio.gnomish.app.port.git.TaskBranchGit
import com.github.oinsio.gnomish.app.port.git.TaskGit
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore
import com.github.oinsio.gnomish.app.port.git.TaskRecord
import com.github.oinsio.gnomish.app.port.git.TaskStoreGit
import com.github.oinsio.gnomish.app.port.git.TaskWorktreeGit
import com.github.oinsio.gnomish.app.port.git.WorktreeSalvager
import com.github.oinsio.gnomish.app.port.tracker.HumanReply
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerTask
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.Decision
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
import com.github.oinsio.gnomish.domain.engine.TaskRun
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.Verdict
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedExecutor
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeRetries
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.status.ReportPlane
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR9, FR10, FR12 (design D3, D10, D12) of add-tracker-port and add-claim-heartbeat: what a
 * just-claimed EXISTING branch is routed to. Four outcomes are possible and they are decided from
 * the branch's own recorded facts, never from the tracker (which post-claim always shows the task
 * as Working held by us):
 *
 * <ul>
 *   <li>the branch already delivered but the finish never landed — reconcile the finish, no engine
 *   <li>the branch parked but the park write never landed — reconcile the park, no engine
 *   <li>the branch is an ESCALATION-kind park — route through the decision dialog
 *   <li>anything else — resume the engine on the return alone
 * </ul>
 *
 * <p>Driven through ports only (design D13(c) of split-into-modules), over the real
 * {@code TakeDispositionResume} / {@code TakeResumeRunner} / {@code TakeDecisionResume} chain.
 *
 * <p>Added by task 8.7 of split-into-modules.
 */
class TakeResumeRoutingSpec extends Specification implements RunChainFakes {

    @TempDir
    Path tempDir

    RegisteredClone registeredClone
    Path worktree

    /** The state.json a scenario wants read back; assignable, since setup() stubs the port once. */
    TaskState recordedState = StartStates.at('build')

    /**
     * How the state.json read behaves — a closure rather than a value, so a scenario can make the
     * read answer EMPTY (the pre-contract tip of FR3) without re-stubbing a port setup() already
     * stubbed.
     */
    Closure<Optional<TaskState>> stateRead = { Optional.of(recordedState) }

    /** What the one read of the registered commit answers: {@code record}, and the state beside it. */
    private Optional<RecordedTask> tip(TaskRecord record) {
        Optional.of(new RecordedTask(record, stateRead.call()))
    }

    Tracker tracker = Mock(Tracker)
    TaskLifecycleStore lifecycleStore = Mock(TaskLifecycleStore)
    TaskBranchGit branches = Stub(TaskBranchGit)
    TaskWorktreeGit worktrees = Stub(TaskWorktreeGit)
    TaskStoreGit store = Stub(TaskStoreGit)

    /** Shared with the container twin's field of the same name; see {@link RunChainFakes#resumingBaseRefGit}. */
    BaseRefGit baseRefGit = resumingBaseRefGit()

    def setup() {
        registeredClone = RegisteredCloneFixture.unregistered(tempDir.resolve('home'), CLONE_DIR)
        worktree = tempDir.resolve('worktrees').resolve('PROJ-1')
        Files.createDirectories(worktree)
        branches.locate(_, _) >> new BranchLocation.Local('refs/heads/gnomish/PROJ-1')
        branches.adopt(_, _, _) >> { Path clone, String taskId, BranchLocation location ->
            new BranchAdoption.AlreadyLocal(taskId)
        }
        branches.classifyShape(_, _) >> new BranchShape.Run(new RunState.InProgress())
        // FR4 of fix-lifecycle-push: the park path runs the delivery fence; a sealed verdict has no
        // Spock dummy, so the routing specs state the delivered case explicitly.
        branches.fenceParkDelivery(_, _) >> new ParkDeliveryVerdict.Delivered()
        worktrees.ensureWorktree(_, _) >> worktree
        worktrees.salvage(_) >> Stub(WorktreeSalvager)
        store.taskRepository(_) >> lifecycleStore
        store.attemptPersistence(_, _, _) >> new InMemoryAttemptPersistence()
        store.readRecordedState(_, _) >> { stateRead.call() }
        // Design D17 of model-task-run-aggregate: the lifecycle write answers each event with the
        // task run's own answer over the tip it reads.
        lifecycleStore.apply(_, _) >> { String id, RunCommand command ->
            written(id, command)
        }
    }

    /** The run the last applied write landed, read by the features that assert what it carried. */
    TaskRun landed

    /**
     * The answer of the write over the tip — the task record and state the stubs read — as the
     * lifecycle write gives it, keeping an applied run.
     */
    private RunChange written(String taskId, RunCommand command) {
        if (command instanceof RunCommand.End) {
            // The outcome of the run's end (task 9.5) is no subject of these routing features, and
            // the terminal boundary reads no answer from it.
            return null
        }
        def tip = store.readRecordedTask(CLONE_DIR, taskId).orElseThrow()
        def answer = RunRepositoryDouble.answer(tip.record().run(tip.state().orElseThrow()), taskId, command)
        if (answer instanceof RunChange.Applied) {
            landed = (answer as RunChange.Applied).run()
        }
        answer
    }

    private TaskGit git() {
        new TaskGit(store, branches, worktrees, HostGitRounds.NONE, baseRefGit, new ClaimEpochBook())
    }

    /** The real routing chain, over the ports above. */
    private TakeDispositionResume resumeChain(ScriptedExecutor executor = new ScriptedExecutor([completedRound()])) {
        def runner = new TakeResumeRunner(slotWiring(assemblyRunning(executor), git(), tracker, registeredClone))
        chainOver(runner, git())
    }

    /** The shared routing table (TakeDispositionResume) over HOST mechanics — design D8. */
    private TakeDispositionResume chainOver(TakeResumeRunner runner, TaskGit git) {
        def mechanics = new HostResumeMechanics(runner, git, registeredClone)
        new TakeDispositionResume(mechanics, new TakeDecisionResume(mechanics), git, VirtualTimeRetries.terminalWrite())
    }

    private TakeResult resume(TakeDispositionResume chain, boolean discardWork = false, TrackerTask task = heldByUs(),
            PipelineDefinition definition = completingPipeline()) {
        def run = new RunOrder(CLONE_DIR, null, definition, discardWork)
        chain.resumeExisting(takeOrder(task, tracker, run), new BranchShape.Run(new RunState.InProgress()))
    }

    /** {@link #completingPipeline} with its one stage {@code manual}: a pass leaves the task at its gate. */
    private PipelineDefinition gatedPipeline() {
        def stage = completingPipeline().stages().first()
        new PipelineDefinition('1', completingPipeline().defaultLimits(), [
            new StageDefinition(stage.name(), stage.purpose(), stage.inputs(), stage.outputs(), stage.executor(),
            stage.instructionsRef(), stage.verify(), stage.limits(), AdvancementMode.MANUAL)
        ])
    }

    // FR10, D10, NFR-C1: the branch's `.gnomish-task/` is GONE — the delivery cleanup commit ran but
    // the tracker finish never did (a dead instance at the finish line). The delivered state is
    // recovered from branch history and the finish posted, with ZERO engine rounds: the paid work
    // already happened and must not be repeated.
    def "reconciles a delivered-but-unfinished branch without running the engine"() {
        given:
        def executor = new ScriptedExecutor([completedRound()])
        // FR5 of fix-envelope-medium: the cleanup commit took the whole envelope off the tip, so
        // the read answers empty. That empty IS the route — no cause chain is inspected.
        store.readRecordedTask(_, _) >> Optional.empty()
        tracker.fetchTask(_) >> heldByUs()
        branches.readDelivered(_, _) >> new DeliveredRecord.Read(new DeliveredBranchState(
                        new TaskContext('PROJ-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), List.<Decision> of()), StartStates.at('build')))

        when:
        def result = resume(resumeChain(executor))

        then:
        1 * tracker.finish(REF, _)
        result instanceof TakeResult.Delivered

        and: 'no round was paid for'
        executor.requests.isEmpty()
    }

    // UX2 of model-task-run-aggregate (design D3 as amended 2026-12-20): the finish is built from
    // the completed commit's record, so a record that cannot be read stops the run for the
    // quarantine park, in its delivered form, before any finish or round.
    def "UX2: a delivered branch whose completed record is #shape stops for the delivered quarantine, with no finish and no round"() {
        given:
        def executor = new ScriptedExecutor([completedRound()])
        tracker.fetchTask(_) >> heldByUs()
        branches.readDelivered(CLONE_DIR, 'PROJ-1') >> new DeliveredRecord.Unreadable(shape)

        when:
        resumeChain(executor).resumeExisting(
                takeOrder(heldByUs(), tracker, new RunOrder(CLONE_DIR, null, completingPipeline(), false)),
                new BranchShape.Delivered())

        then:
        def quarantine = thrown(BranchQuarantineException)
        quarantine.delivered()
        quarantine.shape() == shape
        quarantine.message.contains('is delivered, but the record of its completed commit classifies as')
        0 * tracker.finish(_, _)
        executor.requests.isEmpty()

        where:
        shape << [
            new BranchShape.UnsupportedVersion('task.json', 1, 2),
            new BranchShape.Corrupt('state.json: not a document')
        ]
    }

    // FR3 of harden-task-branch-contract: a PRE-CONTRACT tip — task.json present, state.json
    // absent, because the branch was created before the STARTED commit carried the initial state
    // — is a legal shape, not a fault. It resumes the pipeline's first stage from scratch, which
    // is the crash loop and the unreturnable park FR3 closes.
    // Scenario: git/git-task-persistence / A pre-contract tip is a legal shape
    def "resumes a pre-contract tip at the first stage instead of failing"() {
        given: 'a branch whose task.json reads back but whose state.json is absent'
        def executor = new ScriptedExecutor([completedRound()])
        store.readRecordedTask(_, _) >> { tip(recordWith(null, null, false)) }
        stateRead = { Optional.<TaskState> empty() }
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = resume(resumeChain(executor))

        then: 'the engine really ran — from the first stage, not from an unreadable position'
        !executor.requests.isEmpty()
        executor.requests.first().stage().name() == 'build'
        result instanceof TakeResult.Delivered
    }

    // FR10, NFR-R2 of fix-envelope-medium: only "the tip carries no envelope" is reconciled as a
    // delivery. A read that never ran to its own exit established nothing about the tip, so it
    // surfaces as unavailability and must propagate — reading it as a delivery would let a network
    // or shutdown hiccup finish a task the engine never ran.
    def "lets a tip read that did not run to its exit propagate"() {
        given:
        store.readRecordedTask(_, _) >> {
            throw new BranchTipUnavailableException('refs/heads/gnomish/PROJ-1', 'show', 'TIMEOUT')
        }

        when:
        resume(resumeChain())

        then:
        thrown(BranchTipUnavailableException)
    }

    // FR10, D10, NFR-C1: a park whose durable "tracker-write pending" marker is STILL SET means the
    // park write never landed. The park is re-sent from the branch's own recorded outcome, again
    // with zero engine rounds — and the marker is cleared only once that write confirms.
    def "reconciles an orphaned park without running the engine"() {
        given:
        def executor = new ScriptedExecutor([completedRound()])
        store.readRecordedTask(_, _) >> {
            tip(recordWith(new RecordedOutcome.Paused('build'), null, true))
        }
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = resume(resumeChain(executor))

        then:
        1 * tracker.park(REF, ParkReason.CHECKPOINT, _)
        1 * lifecycleStore.confirmTerminalWrite('PROJ-1')
        result instanceof TakeResult.AwaitingHuman
        executor.requests.isEmpty()
    }

    // FR10: a CLEARED marker means the park did land — a human answered and returned the task — so
    // this is an ordinary resume, not a reconcile. Same recorded outcome, opposite route. The gate
    // is opened by the approval write before the engine runs (FR4 of make-checkpoint-gate-durable);
    // the manual last stage's approval writes the pipeline end, so the run completes with no round.
    def "resumes normally when the park's marker was already cleared"() {
        given:
        def executor = new ScriptedExecutor([completedRound()])
        recordedState = CheckpointMechanicsFixtures.gatedAt('build')
        store.readRecordedTask(_, _) >> {
            tip(recordWith(new RecordedOutcome.Paused('build'), null, false))
        }
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = resume(resumeChain(executor), false, heldByUs(), gatedPipeline())

        then:
        1 * tracker.collectDecisions(REF) >> []
        1 * lifecycleStore.apply('PROJ-1', {
            it instanceof RunCommand.Approve && it.gate() == new Position.AwaitingApproval('build')
        }) >> { String id, RunCommand command ->
            written(id, command)
        }
        landed.state().position() == new Position.PipelineEnd() && landed.state().attempts() == recordedState.attempts()
        1 * lifecycleStore.apply('PROJ-1', new RunCommand.End(new RecordedOutcome.Completed(), TrackerWrite.OWED))
        0 * lifecycleStore.apply(_, {
            !(it instanceof RunCommand.Approve) && !(it instanceof RunCommand.End)
        })
        0 * tracker.park(_, _, _)
        1 * tracker.finish(REF, _)
        result instanceof TakeResult.Delivered
        executor.requests.isEmpty()
    }

    // FR4, FR11 of make-checkpoint-gate-durable: a gate whose park was never recorded (a kill
    // between the round commit and the park commit) is delivered its park — the Paused outcome
    // with its marker, the checkpoint park, the receipt — and nothing is approved or run.
    // Scenario: tracker/tracker-take / A gate killed before its park is delivered, not run
    def "FR11: delivers the park a gate is owed without approving or running anything"() {
        given:
        def executor = new ScriptedExecutor([completedRound()])
        recordedState = CheckpointMechanicsFixtures.gatedAt('build')
        store.readRecordedTask(_, _) >> { tip(recordWith(null, null, false)) }
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = resume(resumeChain(executor), false, heldByUs(), gatedPipeline())

        then:
        1 * lifecycleStore.apply('PROJ-1', new RunCommand.End(new RecordedOutcome.Paused('build'), TrackerWrite.OWED))
        1 * tracker.park(REF, ParkReason.CHECKPOINT, _)
        1 * lifecycleStore.confirmTerminalWrite('PROJ-1')
        0 * lifecycleStore.apply(_, { !(it instanceof RunCommand.End) })
        0 * tracker.finish(*_)
        result instanceof TakeResult.AwaitingHuman
        executor.requests.isEmpty()
    }

    // FR7, NFR-S2 of add-base-ref-resolution (task 6.4): a resumed task never re-resolves its base
    // from data a gnome or a triager can write. The fetched task names a CONFLICTING base
    // designator (unresolvable — reading it could only park), the base-ref fake throws on every
    // fresh-claim read (discovery, refresh), and the resume chain takes no TrustedBaseContext at all;
    // the one base read of the whole resume is the re-resolution of the pinned ref name.
    // Scenario: git/git-task-persistence / Resume re-resolves only the pinned ref
    // Scenario: git/base-ref-resolution / Retargeting a pinned task has no effect
    // Scenario: git/base-ref-resolution / A configuration change does not reach a pinned task
    def "FR7: resume re-resolves only the pinned ref — the task's conflicting base designator is never read"() {
        given:
        def resolved = []
        baseRefGit = recordingResumingBaseRefGit(resolved)
        store.readRecordedTask(_, _) >> { tip(recordPinnedTo('release/1.18')) }
        tracker.fetchTask(_) >> heldByUsNamingConflictingBase()

        when:
        def result = resume(resumeChain(), false, heldByUsNamingConflictingBase())

        then:
        0 * tracker.park(*_)
        0 * tracker.release(*_)
        1 * tracker.finish(REF, _)
        result instanceof TakeResult.Delivered

        and: 'the pinned ref name was the only base read; the designator values never reached git'
        resolved == ['release/1.18']
    }

    // FR9, FR12, D3, D12: an ESCALATION-kind park with a DecisionNeeded report and NO human reply
    // yet is re-parked with the question restated — the run must not proceed on a question nobody
    // answered.
    // Scenario: tracker/tracker-take / Returned without an answer
    def "re-parks a DecisionNeeded escalation that has no reply yet, restating the question"() {
        given:
        def executor = new ScriptedExecutor([completedRound()])
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('which database?'), ConsultOptions.ofGnome([
            UntrustedText.agent('postgres'),
            UntrustedText.agent('sqlite')
        ]))
        store.readRecordedTask(_, _) >> {
            tip(recordWith(new RecordedOutcome.Escalated(report), report, false))
        }
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = resume(resumeChain(executor))

        then:
        1 * tracker.collectDecisions(REF) >> []
        1 * tracker.park(REF, ParkReason.ESCALATION, {
            it.contains('which database?')
        })
        result instanceof TakeResult.AwaitingHuman
        executor.requests.isEmpty()
    }

    // D11 of add-signal-transitions: a stopped transition returned with no reply is still asked, so
    //     the task is re-parked with the transition-stopped report and the Signal: lines a human may
    //     give at its stage, read from the order's law, and nothing runs.
    // Scenario: pipeline/stage-engine / A bare return of a stopped transition leaves the question open
    def "re-parks a stopped transition that has no reply yet, restating its report and the signals a human may give"() {
        given:
        def executor = new ScriptedExecutor([completedRound()])
        def report = TransitionStoppedRenderSpec.STOPPED
        store.readRecordedTask(_, _) >> {
            tip(recordWith(new RecordedOutcome.Escalated(report), report, false))
        }
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = resume(resumeChain(executor), false, heldByUs(), TransitionStoppedRenderSpec.LAW)

        then:
        1 * tracker.collectDecisions(REF) >> []
        1 * tracker.park(REF, ParkReason.ESCALATION, {
            it.startsWith(TransitionStoppedRender.head(report, ReportPlane.COMMENT)
            + '\nA reply may name one of these signals on its first line:\nSignal: again\nSignal: rework\n\n') &&
            it.endsWith(EscalationParkComment.REPLY_REQUIRED_RETURN_PATH)
        })
        result instanceof TakeResult.AwaitingHuman
        (result as TakeResult.AwaitingHuman).report().contains('Signal: rework')
        executor.requests.isEmpty()
    }

    // FR12 of harden-task-branch-contract: the kill window between the decision commit and its
    // acknowledge. The branch already carries the answer, so nothing is re-decided and no round is
    // re-run — only the acknowledge is re-driven, into the same upserted marker.
    // Scenario: tracker/github-tracker / Kill between branch append and acknowledge
    def "FR12: an answered branch whose acknowledge never landed re-drives just the acknowledge"() {
        given:
        store.readRecordedTask(_, _) >> {
            tip(recordWithDecision('use postgres'))
        }
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = resume(resumeChain())

        then: 'the reply the branch already recorded is still pending, so the marker is re-posted'
        tracker.collectDecisions(REF) >> [
            new HumanReply('use postgres', NOW)
        ]
        1 * tracker.acknowledgeDecision(REF, inert('use postgres'))

        and: 'nothing else is repeated — no decision is appended a second time'
        0 * lifecycleStore.apply(_, {
            it instanceof RunCommand.ReturnWithReply
        })
        result instanceof TakeResult.Delivered
    }

    // FR12: the same branch whose acknowledge did land pays one read and writes nothing.
    def "FR12: an answered branch whose acknowledge already landed re-posts nothing"() {
        given:
        store.readRecordedTask(_, _) >> {
            tip(recordWithDecision('use postgres'))
        }
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = resume(resumeChain())

        then:
        tracker.collectDecisions(REF) >> []
        0 * tracker.acknowledgeDecision(_, _)
        result instanceof TakeResult.Delivered
    }

    // FR3 of model-task-run-aggregate (design D4): the tip a bare return left — a visit opened
    // resumed, no round, a decision from an earlier visit — is Created now, not Answered, and the
    // pickup takes the same route either way: the recorded stage resumes, with the branch's
    // decision neither appended again nor acknowledged again.
    // Scenario: lifecycle/task-branch-contract / The corrected state takes the same resume route
    def "a #label tip resumes at the recorded stage"() {
        given:
        def executor = new ScriptedExecutor([completedRound()])
        recordedState = state
        store.readRecordedTask(_, _) >> {
            tip(recordWithDecision('an earlier answer'))
        }
        tracker.fetchTask(_) >> heldByUs()
        tracker.collectDecisions(REF) >> []

        when:
        def run = new RunOrder(CLONE_DIR, null, completingPipeline(), false)
        def result = resumeChain(executor).resumeExisting(takeOrder(heldByUs(), tracker, run), shape)

        then: 'the engine ran the recorded stage'
        executor.requests.first().stage().name() == 'build'
        result instanceof TakeResult.Delivered

        and: 'the decision on the branch is neither appended nor acknowledged again'
        0 * lifecycleStore.apply(_, {
            it instanceof RunCommand.ReturnWithReply
        })
        0 * tracker.acknowledgeDecision(_, _)

        where:
        label | shape | state
        'Created (a bare return\'s visit, an older decision)' | new BranchShape.Run(new RunState.Created()) | StartStates.at('build').resumed()
        'Answered (a decision\'s visit)' | new BranchShape.Run(new RunState.Answered()) | StartStates.at('build').decided()
    }

    // FR9, FR12, D3: with a reply present the decision is acknowledged on the tracker and appended
    // to the task's own decision history (author "tracker" — it came from a comment, not a
    // console), then the engine resumes carrying it.
    // Scenario: tracker/tracker-take / Reply consumed on resume
    def "acknowledges the latest reply, appends it as a decision, and resumes"() {
        given:
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('which database?'), ConsultOptions.ofGnome([
            UntrustedText.agent('postgres'),
            UntrustedText.agent('sqlite')
        ]))
        store.readRecordedTask(_, _) >> {
            tip(recordWith(new RecordedOutcome.Escalated(report), report, false))
        }
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = resume(resumeChain())

        then: 'the LAST reply is the one acted on'
        1 * tracker.collectDecisions(REF) >> [
            new HumanReply('an earlier thought', NOW.minusSeconds(60)),
            new HumanReply('use postgres', NOW),
        ]
        1 * tracker.acknowledgeDecision(REF, inert('use postgres'))
        1 * lifecycleStore.apply('PROJ-1', {
            it instanceof RunCommand.ReturnWithReply && it.answer().decision().body() == 'use postgres' &&
            it.answer().decision().author() == 'tracker'
        }) >> { String id, RunCommand command -> written(id, command) }

        and:
        result instanceof TakeResult.Delivered
    }

    // FR9, D12: an AttemptsExhausted park may resume "on the return alone" — a human returning the
    // task IS the authorization, so with no reply the run proceeds and appends NO decision. FR7 of
    // define-executor-contract: a BudgetExhausted park resumes the same way.
    def "resumes a #report.class.simpleName escalation on the return alone, appending no decision"() {
        given:
        store.readRecordedTask(_, _) >> {
            tip(recordWith(new RecordedOutcome.Escalated(report), report, false))
        }
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = resume(resumeChain())

        then:
        1 * tracker.collectDecisions(REF) >> []
        0 * tracker.park(_, _, _)
        0 * lifecycleStore.apply(_, {
            it instanceof RunCommand.ReturnWithReply
        })
        result instanceof TakeResult.Delivered

        and: 'FR7 of make-checkpoint-gate-durable: the reset lands through the resumed write first'
        1 * lifecycleStore.apply('PROJ-1', new RunCommand.ReturnWithoutReply()) >> { String id, RunCommand command ->
            written(id, command)
        }
        landed.state() == recordedState.resumed()

        where:
        report << [
            new EscalationReport.AttemptsExhausted(3),
            new EscalationReport.BudgetExhausted(UntrustedText.agent('token bound 1000'))
        ]
    }

    // FR7 of make-checkpoint-gate-durable: an INFRA-kind return continues without a reply, so the
    // recorded outcome is consumed — with the attempt reset — by the resumed write before the run.
    // Scenario: tracker/tracker-take / A returned infrastructure park is reset before any stage
    def "FR7: consumes an infrastructure park through the resumed write before resuming"() {
        given:
        def report = new EscalationReport.CannotExecute(UntrustedText.subprocess('adapter crashed'), [])
        store.readRecordedTask(_, _) >> {
            tip(recordWith(new RecordedOutcome.Escalated(report), report, false))
        }
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = resume(resumeChain())

        then:
        1 * lifecycleStore.apply('PROJ-1', new RunCommand.ReturnWithoutReply()) >> { String id, RunCommand command ->
            written(id, command)
        }
        landed.state() == recordedState.resumed()
        0 * tracker.collectDecisions(_)
        1 * tracker.finish(REF, _)
        result instanceof TakeResult.Delivered
    }

    // FR9: an ordinary resume salvages the interrupted attempt's leftovers by default, but
    // --discard-work throws them away instead. The two are mutually exclusive, and which one runs
    // is the whole meaning of the flag.
    def "salvages leftovers by default and discards them under --discard-work"() {
        given:
        def salvager = Mock(WorktreeSalvager)
        def ownWorktrees = Stub(TaskWorktreeGit) {
            ensureWorktree(_, _) >> worktree
            salvage(worktree) >> salvager
        }
        store.readRecordedTask(_, _) >> { tip(recordWith(null, null, false)) }
        tracker.fetchTask(_) >> heldByUs()
        def ownGit = new TaskGit(store, branches, ownWorktrees, HostGitRounds.NONE, baseRefGit, new ClaimEpochBook())
        def runner = new TakeResumeRunner(
                slotWiring(assemblyRunning(new ScriptedExecutor([completedRound()])), ownGit, tracker, registeredClone))
        def chain = chainOver(runner, ownGit)

        when:
        resume(chain, discardWork)

        then:
        (discardWork ? 0 : 1) * salvager.salvage('PROJ-1')
        (discardWork ? 1 : 0) * salvager.discard()

        where:
        discardWork << [false, true]
    }


    // FR10, D10: the other park kind. An orphaned ESCALATED park is re-sent through the escalation
    // exit, not the pause exit — the two write different tracker states, so the recorded outcome
    // decides which, and both clear the pending marker only once the write confirms.
    def "reconciles an orphaned ESCALATED park through the escalation exit"() {
        given:
        def executor = new ScriptedExecutor([completedRound()])
        def report = new EscalationReport.AttemptsExhausted(3)
        store.readRecordedTask(_, _) >> {
            tip(recordWith(new RecordedOutcome.Escalated(report), report, true))
        }
        tracker.fetchTask(_) >> heldByUs()

        when:
        def result = resume(resumeChain(executor))

        then:
        1 * tracker.park(REF, ParkReason.ESCALATION, _)
        1 * lifecycleStore.confirmTerminalWrite('PROJ-1')
        result instanceof TakeResult.AwaitingHuman
        executor.requests.isEmpty()
    }

    // FR12: an appended decision is stamped with the stage the run was parked AT, so the history
    // reads back in pipeline order. A park recorded at the pipeline's END belongs to no stage, and
    // the decision carries no stage rather than a fabricated one.
    def "stamps an appended decision with the parked stage, or with none at the pipeline end"() {
        given:
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('which database?'), ConsultOptions.ofGnome([
            UntrustedText.agent('postgres')
        ]))
        store.readRecordedTask(_, _) >> {
            tip(recordWith(new RecordedOutcome.Escalated(report), report, false))
        }
        recordedState = finalState
        tracker.fetchTask(_) >> heldByUs()

        when:
        resume(resumeChain())

        then:
        1 * tracker.collectDecisions(REF) >> [
            new HumanReply('use postgres', NOW)
        ]
        1 * lifecycleStore.apply('PROJ-1', {
            it instanceof RunCommand.ReturnWithReply && it.answer().decision().stage() == expectedStage
        }) >> { String id, RunCommand command -> written(id, command) }

        where:
        finalState || expectedStage
        StartStates.at('build') || 'build'
        StartStates.inFirstVisit(new Position.PipelineEnd(), 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none()) || null
    }

    // FR9, FR13: a run whose claim is lost mid-flight does not finish the task — the engine stops at
    // the nearest round boundary and the revocation handler takes over, so no tracker write is made
    // on behalf of a claim this instance no longer holds.
    def "hands a run whose claim was revoked mid-flight to the revocation handler"() {
        given:
        def lostFlag = new ClaimLossFlag()
        def book = new ClaimEpochBook()
        book.issued(REF.id(), new ClaimEpoch(1))
        lostFlag.claimLost(REF, new ClaimEpoch(1), 'taken over')
        def held = new TaskGit(store, branches, worktrees, HostGitRounds.NONE, baseRefGit, book)
        store.readRecordedTask(_, _) >> { tip(recordWith(null, null, false)) }
        tracker.fetchTask(_) >> heldByUs()
        def runner = new TakeResumeRunner(slotWiring(assemblyRunning(new ScriptedExecutor([completedRound()])),
        held, tracker, registeredClone, ContainerTakeSupportFixture.hostOnly(), new ClaimTenure(ClaimBeat.NONE, lostFlag)))

        when:
        def result = resume(chainOver(runner, held))

        then: 'the task is never finished on a claim we lost'
        0 * tracker.finish(_, _)
        result instanceof TakeResult.Revoked
    }

    // FR10, D10: a park the ENGINE itself produces clears the pending marker the same way a
    // reconciled one does — the marker exists to say "the tracker write has not confirmed yet", so
    // it is cleared on confirmation whichever path wrote it.
    def "clears the pending marker when the engine's own run parks"() {
        given:
        store.readRecordedTask(_, _) >> { tip(recordWith(null, null, false)) }
        tracker.fetchTask(_) >> heldByUs()
        def runner = new TakeResumeRunner(slotWiring(
                        assemblyRunning(new ScriptedExecutor([
                            completedRound(),
                            completedRound()
                        ]), new Verdict.Fail([])),
                        git(), tracker, registeredClone))

        when:
        def result = resume(chainOver(runner, git()))

        then:
        1 * tracker.park(REF, ParkReason.ESCALATION, _)
        1 * lifecycleStore.confirmTerminalWrite('PROJ-1')
        result instanceof TakeResult.AwaitingHuman
    }
}
