package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.port.git.ParkDeliveryVerdict
import com.github.oinsio.gnomish.app.port.git.TaskBranchGit
import com.github.oinsio.gnomish.app.port.git.TaskGit
import com.github.oinsio.gnomish.app.port.git.TaskStoreGit
import com.github.oinsio.gnomish.app.port.git.TaskWorktreeGit
import com.github.oinsio.gnomish.app.port.tracker.BoundaryKind
import com.github.oinsio.gnomish.app.port.tracker.HumanReply
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerTask
import com.github.oinsio.gnomish.app.take.TakeOutcomeMapper
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.MismatchCause
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.RunChange
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.RunRefusal
import com.github.oinsio.gnomish.domain.engine.RunState
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskRun
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeRetries
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * TakeLoadedBranchRoutes.isEscalationDecision (FR9, D3 of add-tracker-port; FR9, D12): the routing
 * predicate that steers a resumed branch to the decision dialog. It is a genuine ESCALATION-kind park
 * — and so a decision — only when the recorded outcome is {@code Escalated} AND the last escalation
 * report is AttemptsExhausted or DecisionNeeded; every other combination (a Paused/Aborted/null
 * outcome that still carries a stale escalation report, or an INFRA-kind report on an Escalated
 * outcome) resumes on the return alone. The pending-marker deferred-park branch and the git-backed
 * dispatch are proven by the reconcile lifecycle specs.
 *
 * <p>The arms of make-checkpoint-gate-durable (FR4, FR7, FR11; design D2, D4, D8) are driven
 * through {@link TakeLoadedBranchRoutes#route} over mocked mechanics: what is written, in which
 * order, and that a gate whose park was lost runs nothing.
 *
 * FR9, D3 of add-tracker-port; FR9, D12, FR10 of add-claim-heartbeat; FR4, FR7, FR11 of
 * make-checkpoint-gate-durable; FR2 of fix-terminal-receipt-convergence.
 */
class TakeLoadedBranchRoutesSpec extends Specification implements RunChainFakes {

    ResumeMechanics<ResumeBootstrap> mechanics = Mock(ResumeMechanics)
    Tracker tracker = Mock(Tracker)

    private TakeResult route(ResumeBootstrap branch, TaskState recorded, TrackerTask fetched = heldByUs()) {
        mechanics.loadBranch(_, 'PROJ-1') >> at(branch, recorded)
        tracker.fetchTask(_) >> fetched
        def git = new TaskGit(Stub(TaskStoreGit), Stub(TaskBranchGit) {
            fenceParkDelivery(_, _) >> new ParkDeliveryVerdict.Delivered()
        }, Stub(TaskWorktreeGit), new ClaimEpochBook())
        new TakeLoadedBranchRoutes<ResumeBootstrap>(mechanics, new TakeDecisionResume<ResumeBootstrap>(mechanics), git,
                VirtualTimeRetries.terminalWrite())
                .route(takeOrder(heldByUs(), tracker))
    }

    /** The answer of the return with no reply over {@code branch} at {@code recorded}: the task run's own (D17). */
    private static RunChange returned(ResumeBootstrap branch, TaskState recorded) {
        branch.run(recorded).handle(new RunCommand.ReturnWithoutReply())
    }

    private static TaskState exhaustedAt(String stage) {
        def gated = CheckpointMechanicsFixtures.gatedAt(stage)
        StartStates.inFirstVisit(new Position.AtStage(stage), 1, gated.attempts(), gated.totals(), ExecutorVersions.none())
    }

    private static RecordedOutcome escalated() {
        new RecordedOutcome.Escalated(new EscalationReport.AttemptsExhausted(3))
    }

    private static RecordedOutcome mismatched() {
        new RecordedOutcome.Escalated(new EscalationReport.PipelineMismatch(
                        new MismatchCause.RuleGone(new RuleRef('build', new Signal('needs-revision')))))
    }

    private static RecordedOutcome paused() {
        new RecordedOutcome.Paused('build')
    }

    private static ResumeBootstrap bootstrap(RecordedOutcome outcome, boolean pending) {
        LoadedBranchFixtures.host(LoadedBranchFixtures.documents(outcome, null, StartStates.at('build'), pending))
    }

    /** {@code branch} with {@code recorded} as the state of its commit. */
    private static ResumeBootstrap at(ResumeBootstrap branch, TaskState recorded) {
        LoadedBranchFixtures.host(LoadedBranchFixtures.documents(branch.recorded().record(), recorded))
    }

    /** The first step a route takes, thrown by the mocked mechanics so the route is named and nothing else runs. */
    static class RouteTaken extends RuntimeException {
        RouteTaken(String route) {
            super(route)
        }
    }

    /** A recorded state no round has touched, in a visit a decision opened. */
    private static TaskState answeredAt(String stage) {
        new TaskState(new Position.AtStage(stage), new StageVisit(2, VisitOpening.DECIDED), 0, [], UsageSnapshot.EMPTY,
        ExecutorVersions.none(), [], 0)
    }

    // FR15, FR16 of model-task-run-aggregate (design D19): the routes switch over the run state the
    //     run answers, with no default arm, so a run state added later fails the build until the
    //     pickup names it; each state is routed to its own first step
    // Scenario: lifecycle/task-branch-contract / A pickup routes a readable run by its state with no catch-all
    def "a run #expected.simpleName is routed to #step"() {
        given:
        mechanics.resumeWithoutDecision(*_) >> { throw new RouteTaken('run') }
        mechanics.resumeFrom(*_) >> { throw new RouteTaken('return') }
        mechanics.deliveredCleanup(_) >> { throw new RouteTaken('finish') }
        tracker.collectDecisions(_) >> {
            throw new RouteTaken(recorded.atGate() ? 'approve' : 'dialog')
        }

        expect: 'the row stands in the state it names'
        branch.run(recorded).runState().getClass() == expected

        when:
        route(branch, recorded)

        then:
        def taken = thrown(RouteTaken)
        taken.message == step

        where:
        expected | branch | recorded || step
        RunState.Created | bootstrap(null, false) | StartStates.at('build') || 'run'
        RunState.InProgress | bootstrap(null, false) | exhaustedAt('build') || 'run'
        RunState.Answered | bootstrap(null, false) | answeredAt('build') || 'run'
        RunState.AwaitingApproval | bootstrap(paused(), false) | CheckpointMechanicsFixtures.gatedAt('build') || 'approve'
        RunState.Parked | parkedOn(new EscalationReport.AttemptsExhausted(3)) | exhaustedAt('build') || 'dialog'
        RunState.Aborted | bootstrap(new RecordedOutcome.Aborted('build#0', UntrustedText.subprocess('box died')), false) | exhaustedAt('build') || 'return'
        RunState.CompletedUncleaned | bootstrap(new RecordedOutcome.Completed(), false) | exhaustedAt('build') || 'finish'
    }

    // FR15 of model-task-run-aggregate: the table above names every run state there is.
    def "the routing table names every run state"() {
        expect:
        [
            RunState.Created,
            RunState.InProgress,
            RunState.Answered,
            RunState.AwaitingApproval,
            RunState.Parked,
            RunState.Aborted,
            RunState.CompletedUncleaned
        ] as Set == RunState.permittedSubclasses as Set
    }

    // FR10, D10, NFR-C1: a branch is an orphaned park to reconcile ONLY when the tracker-write marker
    //     is still pending AND the recorded outcome is a park (Escalated/Paused); a cleared marker or
    //     a non-park outcome is not.
    def "#label is an orphaned park: #orphaned"() {
        expect:
        TakeLoadedBranchRoutes.isOrphanedPark(bootstrap(outcome, pending)) == orphaned

        where:
        label | outcome | pending || orphaned
        'pending Escalated' | escalated() | true || true
        'pending Paused' | paused() | true || true
        'cleared Escalated' | escalated() | false || false
        'cleared Paused' | paused() | false || false
        'pending Completed' | new RecordedOutcome.Completed() | true || false
        'pending null outcome' | null | true || false
    }

    // FR9, D3, D12: only an Escalated outcome whose report is an ESCALATION kind is a decision park.
    // Scenario: git/git-task-persistence / The last escalation outlives the visit and drives no recovery
    def "#label is a decision park: #decision"() {
        expect:
        TakeLoadedBranchRoutes.isEscalationDecision(outcome, report) == decision

        where:
        label | outcome | report || decision
        'Escalated + AttemptsExhausted' | escalated() | new EscalationReport.AttemptsExhausted(3) || true
        'Escalated + DecisionNeeded' | escalated() | new EscalationReport.DecisionNeeded(UntrustedText.agent('Q?'), ConsultOptions.ofGnome([
            UntrustedText.agent('a'),
            UntrustedText.agent('b')
        ])) || true
        'Escalated + BudgetExhausted' | escalated() | new EscalationReport.BudgetExhausted(UntrustedText.agent('bound')) || true
        'Escalated + INFRA CannotExecute' | escalated() | new EscalationReport.CannotExecute(UntrustedText.subprocess('adapter crashed'), []) || false
        'Escalated + no report' | escalated() | null || false
        'Paused + stale AttemptsExhausted' | paused() | new EscalationReport.AttemptsExhausted(3) || false
        'null outcome + AttemptsExhausted' | null | new EscalationReport.AttemptsExhausted(3) || false
        'null outcome + no report' | null | null || false
    }

    /** One sample report per escalation kind there is, keyed by the permitted subclass of the sealed report. */
    private static final Map<Class<?>, EscalationReport> SAMPLES = [
        new EscalationReport.AttemptsExhausted(3),
        new EscalationReport.DecisionNeeded(UntrustedText.agent('Q?'), ConsultOptions.ofGnome([
            UntrustedText.agent('a'),
            UntrustedText.agent('b')
        ])),
        new EscalationReport.CannotVerify(new CheckRef(0, UntrustedText.manifest('tests')),
        UntrustedText.subprocess('down'), UntrustedText.subprocess('')),
        new EscalationReport.CannotExecute(UntrustedText.subprocess('adapter crashed'), []),
        new EscalationReport.PipelineMismatch(new MismatchCause.StaleStage(UntrustedText.branchDocument('stale-stage'))),
        new EscalationReport.BudgetExhausted(UntrustedText.agent('bound')),
        new EscalationReport.TransitionStopped(
        new RuleRef('build', new Signal('again')), EscalationReport.TransitionStopped.Reason.RULE_LIMIT, 5, []),
    ].collectEntries { [(it.getClass()): it] }

    // FR9 of model-task-run-aggregate (design D8, D12): the routing of a returned park asks the park
    //     reason of its one owner, TakeOutcomeMapper.parkReason, for every kind the sealed report
    //     permits — the decision dialog collects the tracker's replies, the other arm never does
    // Scenario: tracker/tracker-take / The routing of a returned park reads the park reason from its one owner
    def "a returned #type.simpleName park enters the decision dialog exactly when its park reason is ESCALATION"() {
        given: 'a sample of the kind, recorded as the outcome of a returned task and as its last escalation'
        assert report != null
        def branch = LoadedBranchFixtures.host(
                LoadedBranchFixtures.documents(new RecordedOutcome.Escalated(report), report, exhaustedAt('build')))
        def exhausted = exhaustedAt('build')
        def collected = 0
        tracker.collectDecisions(REF) >> {
            collected++
            []
        }
        mechanics.resumeFrom(_, branch) >> returned(branch, exhausted)

        when:
        route(branch, exhausted)

        then: 'the dialog ran exactly when the owner names the park an escalation'
        (collected == 1) == (TakeOutcomeMapper.parkReason(report) == ParkReason.ESCALATION)
        collected <= 1

        and: 'the predicate the routing asks agrees with the owner'
        TakeLoadedBranchRoutes.isEscalationDecision(new RecordedOutcome.Escalated(report), report) ==
                (TakeOutcomeMapper.parkReason(report) == ParkReason.ESCALATION)

        where:
        type << EscalationReport.permittedSubclasses.toList()
        report = SAMPLES[type]
    }

    // FR4: a returned checkpoint — the gate's own park recorded, its marker cleared — is opened by
    //      the approval write BEFORE the engine runs, and the run continues from the approved state
    // Scenario: tracker/tracker-take / Returned checkpoint is approved before the run continues
    def "FR4: a returned gate is approved, then continued from the approved state"() {
        given:
        def approved = CheckpointMechanicsFixtures.runAt(StartStates.at('test'))
        def continued = new TakeResult.AwaitingHuman(approved.state(), ParkReason.CHECKPOINT, 'next gate')
        def calls = []

        when:
        def result = route(bootstrap(paused(), false), CheckpointMechanicsFixtures.gatedAt('build'))

        then:
        1 * tracker.collectDecisions(_) >> []
        1 * mechanics.approveCheckpoint(_, _, Optional.empty()) >> {
            calls << 'approve'; new RunChange.Applied(approved)
        }
        1 * mechanics.resumeWithoutDecision(_, _, approved.state()) >> {
            calls << 'run'; continued
        }
        0 * mechanics.resumeFrom(*_)
        0 * mechanics.recordPark(*_)
        0 * tracker.park(*_)
        calls == ['approve', 'run']
        result.is(continued)
    }

    // FR15 of add-signal-transitions: a gate that holds a signal with no rule in the law, or whose
    //     stage left it, owes no checkpoint, since no approval could open it; the engine is handed
    //     the gate and parks it
    // Scenario: pipeline/stage-transitions / A reply to the mismatch report of a gate is read
    def "FR15: a gate #why, with #label on the tip and no reply, goes to the engine as it stands"() {
        given:
        def parked = new TakeResult.AwaitingHuman(gated, ParkReason.INFRA, 'the rule is gone')

        when:
        def result = route(bootstrap(outcome, false), gated)

        then: 'a reply is looked for only when a park of this gate is recorded, since only its return answers it'
        looked * tracker.collectDecisions(_) >> []
        1 * mechanics.resumeWithoutDecision(_, _, gated) >> parked
        0 * mechanics.recordPark(*_)
        0 * mechanics.approveCheckpoint(*_)
        0 * tracker.park(*_)
        0 * tracker.acknowledgeDecision(*_)
        result.is(parked)

        where:
        why | gated | label | outcome | looked
        'whose pending signal has no rule' | CheckpointMechanicsFixtures.gatedWithSignal('build') | 'no outcome' | null | 0
        'whose pending signal has no rule' | CheckpointMechanicsFixtures.gatedWithSignal('build') | 'a stale escalation' | escalated() | 0
        'whose pending signal has no rule' | CheckpointMechanicsFixtures.gatedWithSignal('build') | 'the returned mismatch' | mismatched() | 1
        'whose pending signal has no rule' | CheckpointMechanicsFixtures.gatedWithSignal('build') | 'its own returned checkpoint' | paused() | 1
        'whose stage left the pipeline' | CheckpointMechanicsFixtures.gatedAt('retired') | 'no outcome' | null | 0
        'whose stage left the pipeline' | CheckpointMechanicsFixtures.gatedAt('retired') | 'the returned mismatch' | mismatched() | 1
    }

    // D25 of add-signal-transitions: the last reply after either park of the gate goes to the task run
    def "FR15: the last reply after #label is handed to the approval of the gate"() {
        given:
        def approved = CheckpointMechanicsFixtures.runAt(StartStates.at('test'))
        def continued = new TakeResult.AwaitingHuman(approved.state(), ParkReason.CHECKPOINT, 'next gate')

        when:
        def result = route(bootstrap(outcome, false), gated)

        then:
        1 * tracker.collectDecisions(_) >> [
            new HumanReply('first', Instant.EPOCH),
            new HumanReply('last', Instant.EPOCH.plusSeconds(1))
        ]
        1 * mechanics.approveCheckpoint(_, _, Optional.of('last')) >> new RunChange.Applied(approved)
        1 * tracker.acknowledgeDecision(_, 'last')
        1 * mechanics.resumeDecided(_, _, approved.context(), approved.state()) >> continued
        0 * mechanics.recordPark(*_)
        0 * tracker.park(*_)
        result.is(continued)

        where:
        label | outcome | gated
        'the checkpoint' | paused() | CheckpointMechanicsFixtures.gatedAt('build')
        'the mismatch, its rule still gone' | mismatched() | CheckpointMechanicsFixtures.gatedWithSignal('build')
        'the mismatch, the law mended' | mismatched() | CheckpointMechanicsFixtures.gatedAt('build')
    }

    // FR4, FR11, D8: a gate whose park was never recorded is parked, not run — the owed Paused
    //      outcome is recorded (with its marker), delivered on the tracker as a checkpoint, and the
    //      marker cleared on receipt; nothing is approved, consumed or run
    // Scenario: tracker/tracker-take / A gate killed before its park is delivered, not run
    // Scenario: lifecycle/task-branch-contract / A gate with a lost park is re-delivered, never run
    def "FR11: a gate whose park was lost (#label) delivers the park and runs nothing"() {
        given:
        def gated = CheckpointMechanicsFixtures.gatedAt('build')
        def calls = []

        when:
        def result = route(bootstrap(outcome, false), gated)

        then: 'a reply answers only a park of this gate a human has read'
        looked * tracker.collectDecisions(_) >> []
        1 * mechanics.recordPark(_, _, new TaskOutcome.Paused(gated, bootstrap(outcome, false).context(), 'build')) >> {
            calls << 'record'
            new ParkDeliveryVerdict.Delivered()
        }
        1 * tracker.park(REF, ParkReason.CHECKPOINT, {
            it.contains('build')
        }) >> {
            calls << 'park'
        }
        1 * mechanics.confirmTerminalWrite(_, _) >> { calls << 'receipt' }
        0 * mechanics.approveCheckpoint(*_)
        0 * mechanics.resumeFrom(*_)
        0 * mechanics.resumeWithoutDecision(*_)
        0 * mechanics.resumeDecided(*_)
        calls == ['record', 'park', 'receipt']
        result instanceof TakeResult.AwaitingHuman
        (result as TakeResult.AwaitingHuman).reason() == ParkReason.CHECKPOINT

        where:
        label | outcome | looked
        'no outcome' | null | 0
        'stale park of another stage' | new RecordedOutcome.Paused('lint') | 0
        'stale escalation' | escalated() | 0
        'returned mismatch, the law mended' | mismatched() | 1
    }

    // FR7, D4: an INFRA-kind return is consumed by the resumed write, carrying the attempt reset,
    //      before the engine runs — and the engine runs from exactly that reset state
    // Scenario: tracker/tracker-take / A returned infrastructure park is reset before any stage
    def "FR7: an infrastructure return lands the resumed write with the reset, then continues"() {
        given:
        def exhausted = exhaustedAt('build')
        def report = new EscalationReport.CannotVerify(new CheckRef(0, UntrustedText.manifest('tests')),
                UntrustedText.subprocess('down'), UntrustedText.subprocess(''))
        def branch = LoadedBranchFixtures.host(
                LoadedBranchFixtures.documents(new RecordedOutcome.Escalated(report), report, exhaustedAt('build')))
        def calls = []

        when:
        route(branch, exhausted)

        then:
        1 * mechanics.resumeFrom(_, branch) >> {
            calls << 'resumed'
            returned(branch, exhausted)
        }
        1 * mechanics.resumeWithoutDecision(_, branch, exhausted.resumed()) >> {
            calls << 'run'; null
        }
        0 * mechanics.approveCheckpoint(*_)
        calls == ['resumed', 'run']
    }

    // FR7: an outcome that burned no budget (an abort retried) is still consumed by the resumed
    //      write, with the state kept as recorded
    def "FR7: an aborted visit is consumed with its recorded state, then continued"() {
        given:
        def recorded = exhaustedAt('build')
        def branch = at(bootstrap(new RecordedOutcome.Aborted('build#0', UntrustedText.subprocess('box died')), false), recorded)
        def calls = []

        when:
        route(branch, recorded)

        then:
        1 * mechanics.resumeFrom(_, branch) >> {
            calls << 'resumed'
            returned(branch, recorded)
        }
        1 * mechanics.resumeWithoutDecision(_, branch, recorded) >> {
            calls << 'run'; null
        }
        calls == ['resumed', 'run']
    }

    // FR7: a bare return of an exhausted stage lands the reset through the resumed write before
    //      the decided resume runs — the reset is never handed over in memory alone
    // Scenario: tracker/tracker-take / Bare return of an exhausted stage resets once
    def "FR7: a bare AttemptsExhausted return writes the reset before resuming"() {
        given:
        def exhausted = exhaustedAt('build')
        def branch = LoadedBranchFixtures.host(LoadedBranchFixtures.documents(escalated(),
                new EscalationReport.AttemptsExhausted(3), exhausted, false))
        def calls = []

        when:
        route(branch, exhausted)

        then:
        1 * tracker.collectDecisions(REF) >> []
        1 * mechanics.resumeFrom(_, branch) >> {
            calls << 'resumed'
            returned(branch, exhausted)
        }
        1 * mechanics.resumeDecided(_, branch, branch.context(), exhausted.resumed()) >> {
            calls << 'run'
            null
        }
        0 * mechanics.appendDecision(*_)
        calls == ['resumed', 'run']
    }

    // FR7: a tip with no recorded outcome has nothing to consume — no resumed write, the run
    //      continues from the recorded state
    def "FR7: a tip with no outcome continues without a resumed write"() {
        given:
        def recorded = StartStates.at('build')
        def branch = bootstrap(null, false)

        when:
        route(branch, recorded)

        then:
        0 * mechanics.resumeFrom(*_)
        1 * mechanics.resumeWithoutDecision(_, branch, recorded)
    }

    private static TrackerTask heldAfter(BoundaryKind boundary) {
        TrackerTaskFixtures.heldAfter(REF, INSTANCE, boundary)
    }

    // FR2, design D6: a checkpoint park that landed on the tracker, whose receipt was lost, then was
    //      returned by the human and claimed again — the receipt is recorded from history and the
    //      approval is consumed in the same pickup; nothing is re-parked
    // Scenario: tracker/tracker-take / A landed park with a lost receipt is not re-driven
    def "FR2: a pending gate park whose tenure boundary is PARK clears the marker and continues with the approval"() {
        given:
        def approved = CheckpointMechanicsFixtures.runAt(StartStates.at('test'))
        def continued = new TakeResult.AwaitingHuman(approved.state(), ParkReason.CHECKPOINT, 'next gate')
        def calls = []

        when:
        def result = route(bootstrap(paused(), true), CheckpointMechanicsFixtures.gatedAt('build'), heldAfter(BoundaryKind.PARK))

        then:
        1 * mechanics.confirmTerminalWrite(_, _) >> { calls << 'receipt' }
        1 * tracker.collectDecisions(_) >> []
        1 * mechanics.approveCheckpoint(_, _, Optional.empty()) >> {
            calls << 'approve'; new RunChange.Applied(approved)
        }
        1 * mechanics.resumeWithoutDecision(_, _, approved.state()) >> {
            calls << 'run'; continued
        }
        0 * tracker.park(*_)
        0 * mechanics.recordPark(*_)
        calls == ['receipt', 'approve', 'run']
        result.is(continued)
    }

    // FR2, design D6: the same for an escalation — the human's reply is consumed after the receipt
    def "FR2: a pending escalation park whose tenure boundary is PARK clears the marker and continues with the reply"() {
        given:
        def exhausted = exhaustedAt('build')
        def branch = LoadedBranchFixtures.host(LoadedBranchFixtures.documents(escalated(),
                new EscalationReport.AttemptsExhausted(3), exhausted, true))
        def calls = []

        when:
        route(branch, exhausted, heldAfter(BoundaryKind.PARK))

        then:
        1 * mechanics.confirmTerminalWrite(_, branch) >> { calls << 'receipt' }
        1 * tracker.collectDecisions(REF) >> { calls << 'reply'; [] }
        1 * mechanics.resumeFrom(_, branch) >> {
            calls << 'resumed'
            returned(branch, exhausted)
        }
        1 * mechanics.resumeDecided(_, branch, branch.context(), exhausted.resumed()) >> {
            calls << 'run'; null
        }
        0 * tracker.park(*_)
        calls == [
            'receipt',
            'reply',
            'resumed',
            'run'
        ]
    }

    // FR2: a park the tracker never carried (the reaper removed the dead claim, or no boundary at
    //      all) is re-driven and the run exits without running a stage
    // Scenario: tracker/tracker-take / A lost park is re-driven
    def "FR2: a pending gate park whose tenure boundary is #boundary is re-driven and runs nothing"() {
        given:
        def calls = []

        when:
        def result = route(bootstrap(paused(), true), CheckpointMechanicsFixtures.gatedAt('build'), heldAfter(boundary))

        then:
        1 * tracker.park(REF, ParkReason.CHECKPOINT, _) >> { calls << 'park' }
        1 * mechanics.confirmTerminalWrite(_, _) >> { calls << 'receipt' }
        0 * mechanics.approveCheckpoint(*_)
        0 * mechanics.resumeWithoutDecision(*_)
        0 * mechanics.resumeFrom(*_)
        calls == ['park', 'receipt']
        result instanceof TakeResult.AwaitingHuman

        where:
        boundary << [
            BoundaryKind.STALE_CLAIM_REMOVED,
            null
        ]
    }

    private static ResumeBootstrap parkedOn(EscalationReport report) {
        LoadedBranchFixtures.host(LoadedBranchFixtures.documents(
                        report == null ? escalated() : new RecordedOutcome.Escalated(report), report))
    }

    private static final TaskRun ANY_RUN = new TaskRun(CheckpointMechanicsFixtures.context(), StartStates.at('build'), null, null, false)
    private static final EscalationReport.DecisionNeeded QUESTION = new EscalationReport.DecisionNeeded(UntrustedText.agent('Q?'), ConsultOptions.ofGnome([]))

    // Design D8, D12 of model-task-run-aggregate: the guard of the dialog asks the park reason of its
    //     one owner, and refuses before the tracker is read for any reason but ESCALATION
    def "the decision dialog refuses a park whose last escalation is #label, reading nothing"() {
        when:
        new TakeDecisionResume<ResumeBootstrap>(mechanics).resume(takeOrder(heldByUs(), tracker), parkedOn(report), exhaustedAt('build'))

        then:
        def fault = thrown(IllegalStateException)
        fault.message == "TakeDecisionResume.resume called for a non-ESCALATION-kind escalation: ${report}".toString()
        0 * tracker._
        0 * mechanics._

        where:
        label | report
        'an infrastructure kind' | new EscalationReport.CannotExecute(UntrustedText.subprocess('adapter crashed'), [])
        'absent' | null
    }

    // Design D17 as amended of model-task-run-aggregate: a return lands an applied run, puts a
    //     question again, or throws the write's refusal; any other answer is an internal fault, and
    //     nothing continues or is acknowledged on it
    def "a #path whose write answers #answer.class.simpleName is an internal fault"() {
        given:
        def branch = parkedOn(report)
        tracker.collectDecisions(REF) >> replies

        when:
        def chain = new TakeDecisionResume<ResumeBootstrap>(mechanics)
        if (path == 'return of an INFRA park') {
            chain.resumeReturned(takeOrder(heldByUs(), tracker), branch, exhaustedAt('build'))
        } else {
            chain.resume(takeOrder(heldByUs(), tracker), branch, exhaustedAt('build'))
        }

        then:
        _ * mechanics.resumeFrom(_, branch) >> answer
        _ * mechanics.appendDecision(_, branch, _, 'go on', _) >> answer
        def fault = thrown(IllegalStateException)
        fault.message == "the return of task PROJ-1 ${detail}".toString()
        0 * mechanics.resumeDecided(*_)
        0 * mechanics.resumeWithoutDecision(*_)
        0 * tracker.acknowledgeDecision(*_)
        0 * tracker.park(*_)

        where:
        path | report | replies | answer | detail
        'bare return of an exhausted limit' | new EscalationReport.AttemptsExhausted(3) | [] | new RunChange.Unchanged(ANY_RUN) | 'changed nothing'
        'bare return of an exhausted limit' | new EscalationReport.AttemptsExhausted(3) | [] | new RunChange.Refused(RunRefusal.NO_OUTCOME) | 'was refused NO_OUTCOME'
        'reply' | QUESTION | [
            new HumanReply('go on', Instant.EPOCH)
        ] | new RunChange.StillAsked(QUESTION) | 'is still asked'
        'reply' | QUESTION | [
            new HumanReply('go on', Instant.EPOCH)
        ] | new RunChange.Unchanged(ANY_RUN) | 'changed nothing'
        'reply' | QUESTION | [
            new HumanReply('go on', Instant.EPOCH)
        ] | new RunChange.Refused(RunRefusal.NO_OUTCOME) | 'was refused NO_OUTCOME'
        'return of an INFRA park' | new EscalationReport.CannotExecute(UntrustedText.subprocess('x'), []) | [] | new RunChange.StillAsked(QUESTION) | 'is still asked'
        'return of an INFRA park' | new EscalationReport.CannotExecute(UntrustedText.subprocess('x'), []) | [] | new RunChange.Unchanged(ANY_RUN) | 'changed nothing'
        'return of an INFRA park' | new EscalationReport.CannotExecute(UntrustedText.subprocess('x'), []) | [] | new RunChange.Refused(RunRefusal.NO_OUTCOME) | 'was refused NO_OUTCOME'
    }
}
