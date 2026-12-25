package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.PassPipelines
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * Where a readable run stands, {@link TaskRun#runState} (design D19 of model-task-run-aggregate):
 * one feature per run state, and one per boundary between two of them. The run state is asked of
 * the state as recorded, before {@link TaskState#startOfStage} filters its rounds, so a run that
 * just advanced or was just approved, holding rounds of the closed visit only, is {@code InProgress}.
 *
 * <p>Implements FR15, FR16, G8 of model-task-run-aggregate (task 12.1).
 */
class RunStateSpec extends Specification {

    static final TaskContext CONTEXT = new TaskContext('TASK-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), [])
    static final Decision EARLIER_DECISION = new Decision('keep it', null, 'alice', null, DecisionScope.TASK)
    static final RecordedOutcome ESCALATED = new RecordedOutcome.Escalated(new EscalationReport.AttemptsExhausted(3))
    static final RecordedOutcome PAUSED = new RecordedOutcome.Paused('build')
    static final RecordedOutcome ABORTED = new RecordedOutcome.Aborted('TASK-1/build/0', UntrustedText.subprocess('disk full'))
    static final RecordedOutcome COMPLETED = new RecordedOutcome.Completed()
    static final Position AT_BUILD = new Position.AtStage('build')
    static final Position GATE = new Position.AwaitingApproval('build')

    static AttemptRecord round(int n = 0) {
        AttemptRecords.of(n, AttemptRecord.Result.PASSED, Instant.EPOCH, [], ExecutorUsage.none(), [], Stop.none())
    }

    /** A state at {@code position} in a visit opened by {@code opening}, holding {@code rounds}. */
    static TaskState state(Position position, VisitOpening opening = VisitOpening.STARTED, List<AttemptRecord> rounds = []) {
        def visit = opening == VisitOpening.STARTED ? StageVisit.first() : new StageVisit(2, opening)
        new TaskState(position, visit, 0, rounds.collect {
            it.inVisit(visit.number())
        }, UsageSnapshot.EMPTY,
        ExecutorVersions.none(), [], 0)
    }

    static TaskRun run(TaskState state, RecordedOutcome outcome = null, TaskContext context = CONTEXT) {
        new TaskRun(context, state, outcome, null, false)
    }

    // --- one feature per run state ---

    // Scenario: lifecycle/task-branch-contract / A started branch with no completed round is Created
    def "a started run with no round and no outcome is Created"() {
        expect:
        run(StartStates.at('build')).runState() == new RunState.Created()
    }

    // Scenario: lifecycle/task-branch-contract / A run underway is InProgress
    def "a run with a round recorded and no outcome is InProgress, at a stage or at the pipeline end"() {
        expect:
        run(state(position, VisitOpening.STARTED, [round()])).runState() == new RunState.InProgress()

        where:
        position << [
            AT_BUILD,
            new Position.PipelineEnd()
        ]
    }

    // Scenario: lifecycle/task-branch-contract / A visit a decision opened with no round is Answered
    // Scenario: lifecycle/task-branch-contract / An appended decision with the outcome cleared is Answered
    def "a visit a decision opened, with no round and no outcome, is Answered"() {
        expect:
        run(state(AT_BUILD, VisitOpening.DECIDED), null, CONTEXT.withDecision(EARLIER_DECISION)).runState() ==
                new RunState.Answered()
    }

    // Scenario: lifecycle/task-branch-contract / A gate classifies by its position, not by the park
    def "a run at a gate is AwaitingApproval whatever its outcome: #variant"() {
        expect:
        run(state(GATE, VisitOpening.STARTED, [round()]), outcome).runState() == new RunState.AwaitingApproval()

        where:
        variant | outcome
        'no outcome (park lost)' | null
        'paused (park landed)' | PAUSED
        'a stale completion' | COMPLETED
        'an escalation' | ESCALATED
        'an abort' | ABORTED
    }

    // Scenario: lifecycle/task-branch-contract / An outcome awaiting a human at a non-gate position is Parked
    def "an escalation or a pause recorded at a non-gate position is Parked, with or without the mark: #variant"() {
        expect:
        new TaskRun(CONTEXT, state(AT_BUILD, VisitOpening.STARTED, [round()]), outcome, null, owed).runState() ==
        new RunState.Parked()

        where:
        variant | outcome | owed
        'an escalation' | ESCALATED | false
        'an escalation, mark owed' | ESCALATED | true
        'a pause' | PAUSED | false
        'a pause, mark owed' | PAUSED | true
    }

    // Scenario: lifecycle/task-branch-contract / An aborted outcome is Aborted
    def "an abort recorded at a non-gate position is Aborted, never Parked"() {
        expect:
        run(state(AT_BUILD, VisitOpening.STARTED, [round()]), ABORTED).runState() == new RunState.Aborted()
    }

    // Scenario: lifecycle/task-branch-contract / A recorded completion awaiting cleanup is CompletedUncleaned
    def "a recorded completion is CompletedUncleaned"() {
        expect:
        run(state(new Position.PipelineEnd(), VisitOpening.STARTED, [round()]), COMPLETED).runState() ==
        new RunState.CompletedUncleaned()
    }

    // --- one feature per boundary between two run states ---

    def "Created and InProgress are one recorded round apart"() {
        expect:
        run(state(AT_BUILD)).runState() == new RunState.Created()
        run(state(AT_BUILD, VisitOpening.STARTED, [round()])).runState() == new RunState.InProgress()
    }

    // Scenario: lifecycle/task-branch-contract / A visit a bare return opened is Created though an older decision exists
    def "with no round, only a visit opened by a decision is Answered: opened #opening is #expected"() {
        expect:
        run(state(AT_BUILD, opening), null, CONTEXT.withDecision(EARLIER_DECISION)).runState() == expected

        where:
        opening || expected
        VisitOpening.DECIDED || new RunState.Answered()
        VisitOpening.RESUMED || new RunState.Created()
        VisitOpening.STARTED || new RunState.Created()
        VisitOpening.ADVANCED || new RunState.Created()
        VisitOpening.APPROVED || new RunState.Created()
    }

    def "Answered and InProgress are one recorded round apart"() {
        expect:
        run(state(AT_BUILD, VisitOpening.DECIDED)).runState() == new RunState.Answered()
        run(state(AT_BUILD, VisitOpening.DECIDED, [round()])).runState() == new RunState.InProgress()
    }

    // Scenario: lifecycle/task-branch-contract / A run that just advanced or was just approved is InProgress
    def "a run that just advanced holds rounds of the closed visit only and is InProgress"() {
        given:
        def definition = PassPipelines.auto('build', 'test')
        def advanced = StartStates.at('build')
                .recordPassAndAdvance(round(), PassPipelines.stageOf(definition, 'build'), definition, ExecutorVersions.none())

        expect: 'the visit is opened advanced, and no round is of it'
        advanced.visit().opening() == VisitOpening.ADVANCED
        advanced.attempts().every { it.visit() != advanced.visit().number() }
        advanced.startOfStage().attempts().isEmpty()

        and: 'the state as recorded is asked, not its start of stage'
        run(advanced).runState() == new RunState.InProgress()
    }

    // Scenario: lifecycle/task-branch-contract / A run that just advanced or was just approved is InProgress
    def "a run that was just approved holds rounds of the closed visit only and is InProgress"() {
        given:
        def definition = PassPipelines.gated('build')
        def atGate = StartStates.at('build')
                .recordPassAndAdvance(round(), PassPipelines.stageOf(definition, 'build'), definition, ExecutorVersions.none())
        def approved = (run(atGate, PAUSED).handle(new RunCommand.Approve(GATE as Position.AwaitingApproval, definition))
                as RunChange.Applied).run()

        expect: 'the visit is opened approved, and no round is of it'
        approved.state().visit().opening() == VisitOpening.APPROVED
        approved.state().attempts().every {
            it.visit() != approved.state().visit().number()
        }
        !approved.state().attempts().isEmpty()

        and:
        approved.runState() == new RunState.InProgress()
    }

    def "InProgress and Parked are one recorded outcome apart"() {
        given:
        def underway = state(AT_BUILD, VisitOpening.STARTED, [round()])

        expect:
        run(underway).runState() == new RunState.InProgress()
        run(underway, ESCALATED).runState() == new RunState.Parked()
    }

    def "a pause is Parked at a stage and AwaitingApproval at its gate"() {
        expect:
        run(state(AT_BUILD, VisitOpening.STARTED, [round()]), PAUSED).runState() == new RunState.Parked()
        run(state(GATE, VisitOpening.STARTED, [round()]), PAUSED).runState() == new RunState.AwaitingApproval()
    }

    def "an abort is Aborted at a stage and AwaitingApproval at a gate"() {
        expect:
        run(state(AT_BUILD, VisitOpening.STARTED, [round()]), ABORTED).runState() == new RunState.Aborted()
        run(state(GATE, VisitOpening.STARTED, [round()]), ABORTED).runState() == new RunState.AwaitingApproval()
    }

    def "Parked and Aborted differ by the recorded outcome alone"() {
        given:
        def underway = state(AT_BUILD, VisitOpening.STARTED, [round()])

        expect:
        run(underway, ESCALATED).runState() == new RunState.Parked()
        run(underway, ABORTED).runState() == new RunState.Aborted()
    }

    def "InProgress and CompletedUncleaned are one recorded completion apart"() {
        given:
        def end = state(new Position.PipelineEnd(), VisitOpening.STARTED, [round()])

        expect:
        run(end).runState() == new RunState.InProgress()
        run(end, COMPLETED).runState() == new RunState.CompletedUncleaned()
    }

    def "an outcome recorded before any round classifies by the outcome, not as Created"() {
        expect:
        run(state(AT_BUILD), outcome).runState() == expected

        where:
        outcome || expected
        ESCALATED || new RunState.Parked()
        ABORTED || new RunState.Aborted()
        COMPLETED || new RunState.CompletedUncleaned()
    }

    // Scenario: lifecycle/task-branch-contract / No shape name collides with a domain type
    def "the seven run states are declared once, and each names itself"() {
        given:
        def every = [
            new RunState.Created(),
            new RunState.InProgress(),
            new RunState.Answered(),
            new RunState.AwaitingApproval(),
            new RunState.Parked(),
            new RunState.Aborted(),
            new RunState.CompletedUncleaned(),
        ]

        expect: 'the instances cover the sealed set exactly'
        every*.getClass() as Set == RunState.permittedSubclasses as Set
        RunState.permittedSubclasses.length == 7

        and: 'each renders its own name'
        every*.label() == [
            'Created',
            'InProgress',
            'Answered',
            'AwaitingApproval',
            'Parked',
            'Aborted',
            'CompletedUncleaned'
        ]

        and: 'the waiting escalation and the landed decision do not borrow the names of their records'
        !(every*.label()).contains('Escalated')
        !(every*.label()).contains('Decision')
    }
}
