package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.Replies
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.DecisionsSection
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.untrustedtext.UntrustedText

/**
 * The state table of the task run (design "State table of the task run" of
 * model-task-run-aggregate), one feature per row, each named "row N: ...", asserting the position,
 * the attempt counter, the round list and the outcome exactly as the code produces them today
 * (NFR-R1 of model-task-run-aggregate). A characterisation spec: it pins the current behaviour so
 * the transitions that replaced {@code advanceTo}, {@code resetAttempts} and {@code approveGate} (tasks 6.2, 6.3, 6.4) change
 * the rows they mean to change, and no other: rows 7, 9 and 10 open a visit on the same stage, row 11
 * opens one past the gate, row 14 opens none (design D1, D6).
 *
 * <p>Rows 1, 9, 10, 11 and 14 are application-layer events. The spec lives in {@code :domain}, so it
 * drives them through the domain call the application site makes today, cited beside each feature;
 * clearing the recorded outcome is the repository write that follows that call and is not visible
 * here. Where a row opens a visit, the engine is then run from the state the row produced, and the
 * first round's number shows whether the stage's history restarted.
 *
 * <p>Rows 7, 9, 10, 11, 14 and 15 are driven a second time through {@link TaskRun#handle} (task 8.1),
 * each answer asserted equal to the state the old call produces; row 15 has no old call, since it
 * changes nothing. The last two features pin the reply at a gate, which the table forbids whatever
 * the outcome says (the state table's note of 2026-12-19), and the bare return there, which it keeps.
 *
 * <p>Implements NFR-R1 of model-task-run-aggregate (task 2.1); FR9, FR14 (task 8.1); FR9, G5 (task 9.7).
 */
class TaskRunStateTableSpec extends DecisionTransitionSpecBase {

    static StageDefinition stageOf(String name, int attemptLimit, AdvancementMode mode = AdvancementMode.AUTO,
            DecisionsSection decisions = null) {
        new StageDefinition(name, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [
            VerifyChecks.builtin('files_exist', [:])
        ], new AutonomyLimits(attemptLimit), mode, false, decisions)
    }

    static Verdict.Fail fail(String message) {
        new Verdict.Fail([
            new Finding(message, null, null)
        ])
    }

    static ExecutionResult failed(ExecutionResult.FailureClass failureClass) {
        new ExecutionResult(new ExecutionResult.Failed(failureClass, UntrustedText.agent('executor said no'), [], null),
        null, ExecutorUsage.none(), new ToolTrace(new AttemptKey('TASK-1', 'build', 0), []), [])
    }

    /** The parked state of row 8: one failed round, then a question on a stage with no arbiter. */
    TaskOutcome.Escalated parkedOnQuestion(StageDefinition build) {
        executor.scripted << completed() << asks()
        builtinRunner.scripted << fail('findingA')
        run(pipeline(build)) as TaskOutcome.Escalated
    }

    // Row 1: (none) --task started, start position chosen--> at stage. A tracker task starts at the
    // start position Advancement chooses, the pipeline's first stage (TrackerTaskSynthesizer,
    // `TaskState.atStart(definition)`); a manual run names its stage (AdHocTaskSynthesizer,
    // `TaskState.atStart(definition, stage)`). No outcome exists yet.
    def "row 1: a started task sits at its start stage with nothing burned or recorded"() {
        given:
        def definition = pipeline(stageOf('build', 3), stageOf('test', 3))

        when:
        def started = TaskState.atStart(definition)

        then:
        started.position() == new Position.AtStage('build')
        started.attemptsUsed() == 0
        started.attempts().isEmpty()
        started.consultsUsed() == 0
        started.pendingPolls().isEmpty()

        when: 'the engine runs from it'
        executor.scripted << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])
        run(definition, started)

        then: 'the first round of the stage is round 0'
        executor.requests[0].stage().name() == 'build'
        executor.requests[0].attempt() == 0
    }

    // Row 2: at stage S --round passed, auto, S not last--> at next stage. The pass commit records the
    // round AND the next position (VerdictTransition via Advancement.positionAfter); the passed
    // round stays in the list, and the next stage's first round replaces it.
    def "row 2: an auto pass of a stage that is not last records the round and moves to the next stage"() {
        given:
        executor.scripted << completed() << completed()
        builtinRunner.scripted << new Verdict.Pass(null, []) << new Verdict.Pass(null, [])

        when:
        def outcome = run(pipeline(stageOf('build', 3), stageOf('test', 3)))

        then: 'the pass commit is at the next stage, the counter zero, the passed round kept'
        def passCommit = persistence.entries[0].state
        passCommit.position() == new Position.AtStage('test')
        passCommit.attemptsUsed() == 0
        passCommit.attempts()*.round() == [0]
        passCommit.attempts()*.result() == [AttemptRecord.Result.PASSED]
        passCommit.attempts()*.stage() == ['build']
        passCommit.consultsUsed() == 0

        and: 'the next stage starts at round 0 and its first round replaces the list'
        executor.requests*.stage()*.name() == ['build', 'test']
        executor.requests[1].attempt() == 0
        persistence.entries[1].state.attempts()*.round() == [0]
        persistence.entries[1].state.attempts()*.stage() == ['test']

        and: 'no outcome is produced between the stages'
        outcome instanceof TaskOutcome.Completed
        persistence.entries.size() == 2
    }

    // Row 3: at stage S --round passed, auto, S last--> pipeline end. The pass commit records the
    // round at PipelineEnd. What Completed.finalState() holds beyond its position is task 2.2's.
    def "row 3: an auto pass of the last stage records the round at the pipeline end"() {
        given:
        executor.scripted << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])

        when:
        def outcome = run(pipeline(stageOf('build', 3)))

        then:
        persistence.entries.size() == 1
        def passCommit = persistence.entries[0].state
        passCommit.position() instanceof Position.PipelineEnd
        passCommit.attemptsUsed() == 0
        passCommit.attempts()*.round() == [0]
        passCommit.attempts()*.result() == [AttemptRecord.Result.PASSED]

        and:
        outcome instanceof TaskOutcome.Completed
        outcome.finalState().position() instanceof Position.PipelineEnd
    }

    // Task 2.2: what Completed.finalState() holds after the last stage passes. Task 2.2 recorded it
    // as the pass commit's state rewritten by advanceTo(PipelineEnd); task 6.3 builds the same value
    // with TaskState.completed() from the position the pass recorded: the position at the pipeline
    // end, the counter and the consult count zero, the round list and the pending polls empty, the
    // totals and the version pin carried from the pass commit. It is NOT the pass commit itself,
    // which keeps the passing round (its consult count is already zeroed by recordPassAndAdvance).
    // The last stage here has a failed round, an answered consult and the pass, so the totals fold
    // every round of the task and the consult.
    def "finalState after the last pass: the pipeline end with the round list dropped and the totals carried"() {
        given: 'build passes; test fails once, asks and is decided, then passes'
        executor.scripted << completed() << completed() << asks() << completed()
        builtinRunner.scripted << new Verdict.Pass(null, []) << fail('findingA') << new Verdict.Pass(null, [])
        arbiter.outcomes << decided()

        when:
        def outcome = run(pipeline(stageOf('build', 3), stageOf('test', 5, AdvancementMode.AUTO, DECISIONS)))

        then: 'the run completes'
        outcome instanceof TaskOutcome.Completed
        executor.requests*.stage()*.name() == [
            'build',
            'test',
            'test',
            'test'
        ]

        and: 'the asking round of the last stage counted its consult'
        persistence.entries.size() == 4
        persistence.entries[2].state.consultsUsed() == 1

        and: 'the pass commit of the last stage keeps its passing round, the consult count zeroed'
        def passCommit = persistence.entries.last().state
        passCommit.position() instanceof Position.PipelineEnd
        passCommit.attemptsUsed() == 0
        passCommit.attempts()*.round() == [0]
        passCommit.attempts()*.stage() == ['test']
        passCommit.attempts()*.result() == [AttemptRecord.Result.PASSED]
        passCommit.consultsUsed() == 0
        passCommit.pendingPolls().isEmpty()
        passCommit.totals().rounds() == 4
        passCommit.totals().byRole().keySet() == [ExecutorRole.DECISION] as Set

        and: 'finalState is the pass commit at the pipeline end with every stage-scoped field dropped'
        def finalState = (outcome as TaskOutcome.Completed).finalState()
        // visit 3: build's pass opened 2, advanced; test's arbiter decision opened 3, decided (row 7)
        finalState == new TaskState(new Position.PipelineEnd(), new StageVisit(3, VisitOpening.DECIDED), 0, [],
        passCommit.totals(), ExecutorVersions.none(), [], 0)
        finalState.visit() == passCommit.visit()
        finalState == new TaskState(passCommit.position(), passCommit.visit(), 0, [], passCommit.totals(),
        passCommit.executorVersions(), [], 0)
        finalState != passCommit
        finalState.position() == new Position.PipelineEnd()
        finalState.attemptsUsed() == 0
        finalState.attempts().isEmpty()
        finalState.consultsUsed() == 0
        finalState.pendingPolls().isEmpty()
        finalState.totals() == passCommit.totals()
        finalState.totals().rounds() == 4
        finalState.executorVersions() == passCommit.executorVersions()

        and: 'the final context carries the arbiter\'s decision'
        (outcome as TaskOutcome.Completed).finalContext().decisions().size() == 1
    }

    // Row 4: at stage S --round passed, manual--> awaiting approval of S. The pass commit records the
    // gate, never past it, and the run pauses with exactly that state (Engine.runStages, MANUAL arm).
    def "row 4: a manual pass records the round at the stage's gate and pauses there"() {
        given:
        executor.scripted << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])

        when:
        def outcome = run(pipeline(stageOf('build', 3, AdvancementMode.MANUAL), stageOf('test', 3)))

        then:
        persistence.entries.size() == 1
        def passCommit = persistence.entries[0].state
        passCommit.position() == new Position.AwaitingApproval('build')
        passCommit.attemptsUsed() == 0
        passCommit.attempts()*.round() == [0]
        passCommit.attempts()*.result() == [AttemptRecord.Result.PASSED]

        and:
        outcome instanceof TaskOutcome.Paused
        (outcome as TaskOutcome.Paused).passedStage() == 'build'
        outcome.finalState().is(passCommit)
        executor.requests.size() == 1
    }

    // Row 5: at stage S --round failed verification, attempts left--> at stage S. The round is
    // recorded and burns one attempt; the next round of the same stage carries the next number.
    def "row 5: a failed round with attempts left records the round, burns an attempt and stays"() {
        given:
        executor.scripted << completed() << completed()
        builtinRunner.scripted << fail('findingA') << new Verdict.Pass(null, [])

        when:
        def outcome = run(pipeline(stageOf('build', 3)))

        then: 'the failure commit stays at the stage with one attempt burned'
        def failCommit = persistence.entries[0].state
        failCommit.position() == new Position.AtStage('build')
        failCommit.attemptsUsed() == 1
        failCommit.attempts()*.round() == [0]
        failCommit.attempts()*.result() == [
            AttemptRecord.Result.QUALITY_FAILURE
        ]

        and: 'the same stage runs again as round 1, the failed round still in the list'
        executor.requests*.stage()*.name() == ['build', 'build']
        executor.requests[1].attempt() == 1
        persistence.entries[1].state.attempts()*.round() == [0, 1]

        and: 'no outcome until the stage ends'
        outcome instanceof TaskOutcome.Completed
    }

    // Row 6: at stage S --round failed verification, attempts exhausted--> parked at S. The round is
    // recorded, burns the last attempt, and the run escalates AttemptsExhausted with that state.
    def "row 6: a failed round at the attempt limit records the round and escalates at the stage"() {
        given:
        executor.scripted << completed() << completed()
        builtinRunner.scripted << fail('findingA') << fail('findingB')

        when:
        def outcome = run(pipeline(stageOf('build', 2)))

        then:
        persistence.entries.size() == 2
        def last = persistence.entries[1].state
        last.position() == new Position.AtStage('build')
        last.attemptsUsed() == 2
        last.attempts()*.round() == [0, 1]
        last.attempts()*.result() == [
            AttemptRecord.Result.QUALITY_FAILURE,
            AttemptRecord.Result.QUALITY_FAILURE
        ]

        and:
        outcome instanceof TaskOutcome.Escalated
        outcome.report() == new EscalationReport.AttemptsExhausted(2)
        outcome.finalState().is(last)
        executor.requests.size() == 2
    }

    // Row 7: at stage S --round stopped, arbiter decided, consult cap not spent--> at stage S. The
    // asking round is committed with the consult counted, then the decision lands with
    // TaskState.decided() of that commit (DecisionTransition.acted), which opens the next visit,
    // decided, and the stage continues from that state.
    def "row 7: an arbiter's decision records the round and the decision and restarts the stage's history"() {
        given: 'a failed round, then a round that asks and is decided, then a passing round'
        executor.scripted << completed() << asks() << completed()
        builtinRunner.scripted << fail('findingA') << new Verdict.Pass(null, [])
        arbiter.outcomes << decided()

        when:
        def outcome = run(pipeline(stageOf('plan', 5, AdvancementMode.AUTO, DECISIONS)))

        then: 'the asking round is committed at the stage, unburned, the consult counted'
        def asking = persistence.entries[1].state
        asking.position() == new Position.AtStage('plan')
        asking.attemptsUsed() == 1
        asking.attempts()*.round() == [0, 1]
        asking.attempts()*.result() == [
            AttemptRecord.Result.QUALITY_FAILURE,
            AttemptRecord.Result.DECISION_NEEDED
        ]
        asking.consultsUsed() == 1

        and: 'the decision is recorded once with the reset: same stage, nothing burned, no rounds, the consult kept'
        arbiter.recorded.size() == 1
        TaskState reset = arbiter.recorded[0].reset
        reset == asking.decided()
        reset.visit() == asking.visit().next(VisitOpening.DECIDED)
        reset.position() == new Position.AtStage('plan')
        reset.attemptsUsed() == 0
        reset.attempts().isEmpty()
        reset.consultsUsed() == 1

        and: 'the stage continues from round 0, briefed with the decision'
        executor.requests*.attempt() == [0, 1, 0]
        executor.requests[2].context().decisions().size() == 1
        persistence.entries[2].state.attempts()*.round() == [0]
        persistence.entries[2].state.attempts()*.result() == [AttemptRecord.Result.PASSED]

        and:
        outcome instanceof TaskOutcome.Completed
    }

    // Row 8: at stage S --round stopped otherwise--> parked at S. A question on a stage that declares
    // no arbiter: the round is recorded unburned and the run escalates DecisionNeeded
    // (DecisionTransition.route -> escalated).
    def "row 8: a stopped round no arbiter answers records the round and escalates at the stage"() {
        when:
        def outcome = parkedOnQuestion(stageOf('build', 3))

        then:
        persistence.entries.size() == 2
        def last = persistence.entries[1].state
        last.position() == new Position.AtStage('build')
        last.attemptsUsed() == 1
        last.attempts()*.round() == [0, 1]
        last.attempts()*.result() == [
            AttemptRecord.Result.QUALITY_FAILURE,
            AttemptRecord.Result.DECISION_NEEDED
        ]

        and:
        outcome.report() instanceof EscalationReport.DecisionNeeded
        outcome.finalState().is(last)
        arbiter.consults.isEmpty()
    }

    // Row 9: parked at S --human replied, a decision is admissible--> at stage S. The decision is
    // appended with TaskState.decided() of the parked state, which opens the next visit, decided:
    // TakeDecisionResume.ackAndResume on `take`, EscalationResume.decide on `run --resume`; TaskRepository#appendDecision
    // (TaskRepository.java:100) clears the outcome in the same commit.
    def "row 9: a human reply resets the parked stage's history at the same stage"() {
        given:
        def build = stageOf('build', 3)
        def parked = parkedOnQuestion(build)

        when:
        def reset = parked.finalState().decided()

        then:
        reset.position() == new Position.AtStage('build')
        reset.visit() == parked.finalState().visit().next(VisitOpening.DECIDED)
        reset.attemptsUsed() == 0
        reset.attempts().isEmpty()
        reset.consultsUsed() == parked.finalState().consultsUsed()

        when: 'the engine runs from the reset state'
        executor.scripted << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])
        def outcome = run(pipeline(build), reset)

        then: 'the stage runs again from round 0'
        executor.requests.last().stage().name() == 'build'
        executor.requests.last().attempt() == 0
        persistence.entries.last().state.attempts()*.round() == [0]
        outcome instanceof TaskOutcome.Completed
    }

    // Row 10: parked at S --returned with no reply, the escalation allows it--> at stage S. An
    // AttemptsExhausted park returned bare is resumed from TaskState.resumed(), which opens the next
    // visit, resumed: TakeDecisionResume.resume (also for BudgetExhausted, and resumeReturned for an
    // INFRA-kind escalation), EscalationResume.decide with no decision; TaskRepository#resumeFrom (TaskRepository.java:150)
    // clears the outcome in the same commit.
    def "row 10: a bare return of an exhausted park resets the stage's history at the same stage"() {
        given:
        def build = stageOf('build', 2)
        executor.scripted << completed() << completed()
        builtinRunner.scripted << fail('findingA') << fail('findingB')
        def parked = run(pipeline(build)) as TaskOutcome.Escalated
        assert parked.report() == new EscalationReport.AttemptsExhausted(2)

        when:
        def reset = parked.finalState().resumed()

        then:
        reset.position() == new Position.AtStage('build')
        reset.visit() == parked.finalState().visit().next(VisitOpening.RESUMED)
        reset.attemptsUsed() == 0
        reset.attempts().isEmpty()

        when: 'the engine runs from the reset state'
        executor.scripted << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])
        def outcome = run(pipeline(build), reset)

        then: 'the stage is not exhausted on entry and runs again from round 0'
        executor.requests.size() == 3
        executor.requests.last().attempt() == 0
        persistence.entries.last().state.attempts()*.round() == [0]
        outcome instanceof TaskOutcome.Completed
    }

    // Row 11: awaiting approval of S --approval, the tip is at that gate--> at next stage or pipeline
    // end. CheckpointApproval.approve calls TaskState.approved(definition); the position moves
    // past the gate, the next visit opens, approved, and the attempt history is left untouched. TaskRepository#approveCheckpoint
    // (TaskRepository.java:127) clears the outcome in the same commit. The next stage's run then
    // drops the passed round through Engine.resumedFrom (TaskState.startOfStage).
    def "row 11: an approval moves past the gate and leaves the history as recorded"() {
        given:
        def definition = pipeline(stageOf('build', 3, AdvancementMode.MANUAL), stageOf('test', 3))
        executor.scripted << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])
        def paused = run(definition) as TaskOutcome.Paused

        when:
        def approved = paused.finalState().approved(definition)

        then:
        approved.position() == new Position.AtStage('test')
        approved.visit() == paused.finalState().visit().next(VisitOpening.APPROVED)
        approved.attemptsUsed() == 0
        approved.attempts()*.round() == [0]
        approved.attempts()*.result() == [AttemptRecord.Result.PASSED]
        approved.attempts()*.stage() == ['build']

        when: 'the engine runs from the approved state'
        executor.scripted << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])
        def outcome = run(definition, approved)

        then: 'the next stage starts at round 0 and its first round replaces the list'
        executor.requests.last().stage().name() == 'test'
        executor.requests.last().attempt() == 0
        persistence.entries.last().state.attempts()*.round() == [0]
        persistence.entries.last().state.attempts()*.stage() == ['test']
        outcome instanceof TaskOutcome.Completed

        when: 'the gate is on the last stage'
        def lastGate = pipeline(stageOf('build', 3, AdvancementMode.MANUAL))
        def atEnd = StartStates.inFirstVisit(new Position.AwaitingApproval('build'), 0, paused.finalState().attempts(),
                UsageSnapshot.EMPTY, ExecutorVersions.none()).approved(lastGate)

        then: 'the approval moves to the pipeline end, the history again untouched'
        atEnd.position() instanceof Position.PipelineEnd
        atEnd.attemptsUsed() == 0
        atEnd.attempts()*.round() == [0]
    }

    // Row 12: at stage S --executor could not run, budget spent--> parked at S. A `failed/limit`
    // round is recorded unburned and escalates BudgetExhausted; a round the executor could not run
    // at all (`failed/infrastructure`) records nothing and escalates CannotExecute from the entry
    // state (StageAttemptLoop, Unrecorded arm).
    def "row 12: a round the executor could not finish records the round when one ran and escalates"() {
        given:
        executor.scripted << completed() << failed(failureClass)
        builtinRunner.scripted << fail('findingA')

        when:
        def outcome = run(pipeline(stageOf('build', 3)))

        then: 'the escalation is at the stage, the failed round still burned'
        outcome instanceof TaskOutcome.Escalated
        reportType.isInstance(outcome.report())
        outcome.finalState().position() == new Position.AtStage('build')
        outcome.finalState().attemptsUsed() == 1
        outcome.finalState().attempts()*.round() == rounds
        outcome.finalState().attempts()*.result() == results

        and: 'a recorded round has its own commit; an unrecorded one has none'
        persistence.entries.size() == commits
        outcome.finalState() == persistence.entries.last().state

        where:
        failureClass | reportType | rounds | commits | results
        ExecutionResult.FailureClass.LIMIT | EscalationReport.BudgetExhausted | [0, 1] | 2 | [
            AttemptRecord.Result.QUALITY_FAILURE,
            AttemptRecord.Result.BUDGET_EXHAUSTED
        ]
        ExecutionResult.FailureClass.INFRASTRUCTURE | EscalationReport.CannotExecute | [0] | 1 | [
            AttemptRecord.Result.QUALITY_FAILURE
        ]
    }

    // Row 13: at stage S --run aborted--> aborted at S. The round's commit throws; the run ends
    // Aborted at the round's key, carrying the state that commit was writing (AttemptJournal.commit).
    def "row 13: a run whose commit fails ends aborted at the stage with the round it was writing"() {
        given:
        executor.scripted << completed()
        builtinRunner.scripted << fail('findingA')
        persistence.failOnCall = 1

        when:
        def outcome = run(pipeline(stageOf('build', 3)))

        then:
        outcome instanceof TaskOutcome.Aborted
        (outcome as TaskOutcome.Aborted).failedAt() == new AttemptKey('TASK-1', 'build', 0)
        outcome.finalState().position() == new Position.AtStage('build')
        outcome.finalState().attemptsUsed() == 1
        outcome.finalState().attempts()*.round() == [0]
        outcome.finalState().attempts()*.result() == [
            AttemptRecord.Result.QUALITY_FAILURE
        ]
        executor.requests.size() == 1
    }

    // Row 14: aborted at S (or a legacy pause recorded past its stage) --returned with no reply--> at
    // stage S. TakeLoadedBranchRoutes.java:129-130 routes the recorded outcome to
    // TakeDecisionResume.resumeReturned, which keeps the state as recorded for any outcome but an
    // escalation, which alone goes through TaskState.resumed() (TakeDecisionResume.resumeReturned);
    // TaskRepository#resumeFrom clears the outcome. No visit-opening transition is called, so no
    // visit is opened: the stage continues its history in the visit the abort was recorded in.
    def "row 14: a bare return of an aborted run keeps the state as recorded and continues the stage"() {
        given:
        def build = stageOf('build', 3)
        executor.scripted << completed()
        builtinRunner.scripted << fail('findingA')
        persistence.failOnCall = 1
        def aborted = run(pipeline(build)) as TaskOutcome.Aborted
        persistence.failOnCall = 0

        when: 'the return keeps the recorded state'
        def kept = aborted.finalState()

        then:
        kept.position() == new Position.AtStage('build')
        kept.visit() == StageVisit.first()
        kept.attemptsUsed() == 1
        kept.attempts()*.round() == [0]

        when: 'the engine runs from it'
        executor.scripted << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])
        def outcome = run(pipeline(build), kept)

        then: 'the stage continues at round 1, the burned attempt and the earlier round carried'
        executor.requests.last().attempt() == 1
        def resumedCommit = persistence.entries.last().state
        resumedCommit.attempts()*.round() == [0, 1]
        resumedCommit.attempts()*.visit() == [1, 1]
        resumedCommit.attempts()*.result() == [
            AttemptRecord.Result.QUALITY_FAILURE,
            AttemptRecord.Result.PASSED
        ]
        resumedCommit.position() instanceof Position.PipelineEnd
        outcome instanceof TaskOutcome.Completed
    }

    // --- Rows 7, 9, 10, 11, 14 and 15 through TaskRun.handle (task 8.1; design D8, D17) ---
    // Each row is driven as a lifecycle event of the run the engine left, and the answer is asserted
    // to be the state the old call above produces, so group 9 can move each caller to `handle`
    // without changing a row. The engine then runs from the answered state where the row continues.

    static final Decision REPLY = new Decision('keep it', null, 'alice', null, DecisionScope.TASK)

    def "row 7 through handle: the arbiter's decision on the asking commit is the reset the engine recorded"() {
        given: 'a failed round, then a round that asks and is decided, then a passing round'
        executor.scripted << completed() << asks() << completed()
        builtinRunner.scripted << fail('findingA') << new Verdict.Pass(null, [])
        arbiter.outcomes << decided()
        run(pipeline(stageOf('plan', 5, AdvancementMode.AUTO, DECISIONS)))
        def asking = persistence.entries[1].state
        def decision = arbiter.recorded[0].decision as Decision

        when:
        def change = new TaskRun(CONTEXT, asking, null, null, false).handle(new RunCommand.ArbiterDecided(decision, RuleFreeLaw.DEFINITION))

        then: 'the decision is recorded, in the visit the engine opened, at the same stage'
        change instanceof RunChange.Applied
        def decided = (change as RunChange.Applied).run()
        decided.state() == arbiter.recorded[0].reset
        decided.state().visit() == asking.visit().next(VisitOpening.DECIDED)
        decided.state().attemptsUsed() == 0
        decided.state().consultsUsed() == 1
        decided.context().decisions() == [decision]
        decided.outcome() == null
    }

    def "row 9 through handle: a reply on the parked run records the decision and the stage runs again from round 0"() {
        given:
        def build = stageOf('build', 3)
        def parked = parkedOnQuestion(build)
        def taskRun = new TaskRun(CONTEXT, parked.finalState(), new RecordedOutcome.Escalated(parked.report()), parked.report(), true)

        when:
        def change = taskRun.handle(Replies.returned(REPLY, RuleFreeLaw.DEFINITION))

        then:
        change == new RunChange.Applied(new TaskRun(CONTEXT.withDecision(REPLY), parked.finalState().decided(), null,
                parked.report(), false))
        def reset = (change as RunChange.Applied).run().state()
        reset.position() == new Position.AtStage('build')
        reset.visit() == parked.finalState().visit().next(VisitOpening.DECIDED)
        reset.attemptsUsed() == 0
        reset.attempts().isEmpty()

        when: 'the engine runs from the answered state'
        executor.scripted << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])
        def outcome = run(pipeline(build), reset)

        then:
        executor.requests.last().attempt() == 0
        persistence.entries.last().state.attempts()*.round() == [0]
        outcome instanceof TaskOutcome.Completed
    }

    def "row 10 through handle: a bare return of an exhausted park resumes and the stage is not exhausted on entry"() {
        given:
        def build = stageOf('build', 2)
        executor.scripted << completed() << completed()
        builtinRunner.scripted << fail('findingA') << fail('findingB')
        def parked = run(pipeline(build)) as TaskOutcome.Escalated
        def taskRun = new TaskRun(CONTEXT, parked.finalState(), new RecordedOutcome.Escalated(parked.report()), parked.report(), true)

        when:
        def change = taskRun.handle(new RunCommand.ReturnWithoutReply())

        then:
        change == new RunChange.Applied(new TaskRun(CONTEXT, parked.finalState().resumed(), null, parked.report(), false))
        def reset = (change as RunChange.Applied).run().state()
        reset.visit() == parked.finalState().visit().next(VisitOpening.RESUMED)
        reset.attemptsUsed() == 0

        when: 'the engine runs from the answered state'
        executor.scripted << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])
        def outcome = run(pipeline(build), reset)

        then:
        executor.requests.size() == 3
        executor.requests.last().attempt() == 0
        outcome instanceof TaskOutcome.Completed
    }

    def "row 11 through handle: the approval of the paused run moves past the gate and the next stage runs"() {
        given:
        def definition = pipeline(stageOf('build', 3, AdvancementMode.MANUAL), stageOf('test', 3))
        executor.scripted << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])
        def paused = run(definition) as TaskOutcome.Paused
        def taskRun = new TaskRun(CONTEXT, paused.finalState(), new RecordedOutcome.Paused('build'), null, true)

        when:
        def change = taskRun.handle(new RunCommand.Approve(new Position.AwaitingApproval('build'), definition))

        then:
        change == new RunChange.Applied(new TaskRun(CONTEXT, paused.finalState().approved(definition), null, null, false))
        def approved = (change as RunChange.Applied).run().state()
        approved.position() == new Position.AtStage('test')
        approved.visit() == paused.finalState().visit().next(VisitOpening.APPROVED)
        approved.attempts()*.stage() == ['build']

        when: 'the engine runs from the answered state'
        executor.scripted << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])
        def outcome = run(definition, approved)

        then:
        executor.requests.last().stage().name() == 'test'
        executor.requests.last().attempt() == 0
        outcome instanceof TaskOutcome.Completed
    }

    def "row 14 through handle: a bare return of the aborted run keeps the state and the stage continues at round 1"() {
        given:
        def build = stageOf('build', 3)
        executor.scripted << completed()
        builtinRunner.scripted << fail('findingA')
        persistence.failOnCall = 1
        def aborted = run(pipeline(build)) as TaskOutcome.Aborted
        persistence.failOnCall = 0
        def taskRun = new TaskRun(CONTEXT, aborted.finalState(),
                new RecordedOutcome.Aborted(aborted.failedAt().toString(), UntrustedText.subprocess('disk full')), null, false)

        when:
        def change = taskRun.handle(new RunCommand.ReturnWithoutReply())

        then: 'the state is kept as recorded, no visit opened'
        change == new RunChange.Applied(new TaskRun(CONTEXT, aborted.finalState(), null, null, false))
        def kept = (change as RunChange.Applied).run().state()
        kept.visit() == StageVisit.first()

        when: 'the engine runs from it'
        executor.scripted << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])
        def outcome = run(pipeline(build), kept)

        then:
        executor.requests.last().attempt() == 1
        persistence.entries.last().state.attempts()*.visit() == [1, 1]
        outcome instanceof TaskOutcome.Completed
    }

    // Row 15: parked at S --returned with no reply, the escalation asks a question--> parked at S.
    // No transition: the question is put again, and the run is left as it is.
    def "row 15 through handle: a bare return of a question is still asked and the run is left parked"() {
        given:
        def parked = parkedOnQuestion(stageOf('build', 3))
        def recorded = new RecordedOutcome.Escalated(parked.report())
        def taskRun = new TaskRun(CONTEXT, parked.finalState(), recorded, parked.report(), true)

        when:
        def change = taskRun.handle(new RunCommand.ReturnWithoutReply())

        then:
        change == new RunChange.StillAsked(parked.report() as EscalationReport.DecisionNeeded)
        taskRun.outcome() == recorded
        taskRun.state().is(parked.finalState())
    }

    // A reply at a gate is judged by its first line, before the outcome is read, the escalation a gate
    // can carry (a PipelineMismatch, EnginePreflight.admit) included (rows 21 and 23 of
    // add-signal-transitions, which replace the note of 2026-12-19 that refused every reply there).
    def "a reply at a gate whose first line is a mistyped signal is refused whatever the run records: #what"() {
        given:
        def gate = StartStates.inFirstVisit(new Position.AwaitingApproval('build'), 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none())
        def taskRun = new TaskRun(CONTEXT, gate, outcome, null, true)

        expect:
        taskRun.handle(Replies.returned(REPLY, new UnhonouredLine.OfSignal('Signal:build'), RuleFreeLaw.DEFINITION)) == new RunChange.Refused(RunRefusal.REPLY_AT_GATE)

        where:
        [what, outcome] << gateOutcomes()
    }

    def "a reply at a gate that opens with no signal line approves it whatever the run records: #what"() {
        given:
        def gate = StartStates.inFirstVisit(new Position.AwaitingApproval('build'), 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none())
        def taskRun = new TaskRun(CONTEXT, gate, outcome, null, true)

        expect:
        taskRun.handle(Replies.returned(REPLY, RuleFreeLaw.DEFINITION)) ==
                new RunChange.Applied(new TaskRun(CONTEXT.withDecision(REPLY), gate.approved(RuleFreeLaw.DEFINITION), null, null, false))

        where:
        [what, outcome] << gateOutcomes()
    }

    // The bare return of the escalation a gate carries is unchanged: it resumes at the gate.
    def "a bare return of an escalation recorded at a gate resumes at the gate"() {
        given:
        def gate = StartStates.inFirstVisit(new Position.AwaitingApproval('build'), 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none())
        def mismatch = EscalationKindSpec.SAMPLES[EscalationReport.PipelineMismatch]
        def taskRun = new TaskRun(CONTEXT, gate, new RecordedOutcome.Escalated(mismatch), null, true)

        expect:
        taskRun.handle(new RunCommand.ReturnWithoutReply()) ==
                new RunChange.Applied(new TaskRun(CONTEXT, gate.resumed(), null, null, false))
    }

    static List<List<Object>> gateOutcomes() {
        def outcomes = [
            ['no outcome', null],
            [
                'a pause at the gate',
                new RecordedOutcome.Paused('build')
            ],
            [
                'an abort',
                new RecordedOutcome.Aborted('TASK-1/build/0', UntrustedText.subprocess('disk full'))
            ],
            [
                'a completion',
                new RecordedOutcome.Completed()
            ],
        ]
        EscalationKindSpec.SAMPLES.values().each {
            outcomes << [
                'an escalation, ' + it.getClass().simpleName,
                new RecordedOutcome.Escalated(it)
            ]
        }
        outcomes
    }
}
