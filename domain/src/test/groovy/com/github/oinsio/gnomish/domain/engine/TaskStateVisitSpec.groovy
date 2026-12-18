package com.github.oinsio.gnomish.domain.engine

import static com.github.oinsio.gnomish.domain.engine.TaskRunStateTableSpec.fail
import static com.github.oinsio.gnomish.domain.engine.TaskRunStateTableSpec.failed
import static com.github.oinsio.gnomish.domain.engine.TaskRunStateTableSpec.stageOf

import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.PassPipelines
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import java.time.Instant

/**
 * The current stage visit of {@link TaskState} (design D1, D2 of model-task-run-aggregate): one
 * feature per row of the state table in {@code design.md}. A row that opens a visit (1, 2, 7, 9, 10,
 * 11) raises the visit number by one and names its opening; every other row (3, 4, 5, 6, 8, 12, 13,
 * 14) keeps the visit as it was. Every recorded round names the visit it ran in, the pass commit
 * under the visit it closes.
 *
 * <p>Rows 7, 9 and 10 open their visit through {@link TaskState#decided} and {@link
 * TaskState#resumed}, row 11 through {@link TaskState#approved}; those rows are driven through the
 * transition itself here (design D6).
 *
 * <p>The start of a visit, {@link TaskState#startOfStage}, keeps the rounds whose visit number is the
 * state's (design D2); a legacy record, which names no visit, goes through the same filter, and the
 * rule of before is the state mapper's legacy read, which stamps the closed visit's rounds (design D3,
 * task 4.2; {@code StateLegacyReadSpec}).
 *
 * <p>Implements FR1, FR2 of model-task-run-aggregate (task 3.1); FR3, FR4 (task 3.2).
 */
class TaskStateVisitSpec extends DecisionTransitionSpecBase {

    /** A pipeline whose stage {@code build} is followed by {@code test}. */
    private static final PipelineDefinition BUILD_TEST = PassPipelines.auto('build', 'test')

    static final StageVisit FIRST = new StageVisit(1, VisitOpening.STARTED)

    static AttemptRecord round(int n, AttemptRecord.Result result = AttemptRecord.Result.PASSED) {
        AttemptRecords.of(n, result, Instant.EPOCH, [], ExecutorUsage.none(), [], Stop.none())
    }

    // Row 1: (none) --task started--> at stage, visit 1 opened `started`.
    def "row 1: a started task is in visit 1, opened by the start"() {
        when:
        def started = TaskState.atStart(AdvancementStartSpec.DEFINITION)

        then:
        started.visit() == FIRST
        started.visit() == StageVisit.first()
    }

    // Row 2: at stage S --round passed, auto, S not last--> at next stage, a visit opened `advanced`;
    // the passing round is recorded under the visit it closes.
    def "row 2: an auto pass to the next stage opens the next visit, the round under the closed one"() {
        given:
        executor.scripted << completed() << completed()
        builtinRunner.scripted << new Verdict.Pass(null, []) << new Verdict.Pass(null, [])

        when:
        run(pipeline(stageOf('build', 3), stageOf('test', 3)))

        then: 'the pass commit opens visit 2 and records the round in visit 1'
        def passCommit = persistence.entries[0].state
        passCommit.position() == new Position.AtStage('test')
        passCommit.visit() == new StageVisit(2, VisitOpening.ADVANCED)
        passCommit.attempts()*.visit() == [1]

        and: 'the next stage runs its round in visit 2'
        persistence.entries[1].state.attempts()*.visit() == [2]
        persistence.entries[1].state.visit() == new StageVisit(2, VisitOpening.ADVANCED)
    }

    // Row 3: at stage S --round passed, auto, S last--> pipeline end; no visit opened.
    def "row 3: an auto pass of the last stage opens no visit"() {
        given:
        executor.scripted << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])

        when:
        def outcome = run(pipeline(stageOf('build', 3)))

        then:
        def passCommit = persistence.entries[0].state
        passCommit.position() instanceof Position.PipelineEnd
        passCommit.visit() == FIRST
        passCommit.attempts()*.visit() == [1]
        (outcome as TaskOutcome.Completed).finalState().visit() == FIRST
    }

    // Row 4: at stage S --round passed, manual--> awaiting approval of S; no visit opened.
    def "row 4: a manual pass records the gate and opens no visit"() {
        given:
        executor.scripted << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])

        when:
        def outcome = run(pipeline(stageOf('build', 3, AdvancementMode.MANUAL), stageOf('test', 3)))

        then:
        def passCommit = persistence.entries[0].state
        passCommit.position() == new Position.AwaitingApproval('build')
        passCommit.visit() == FIRST
        passCommit.attempts()*.visit() == [1]
        outcome.finalState().visit() == FIRST
    }

    // Row 5: at stage S --round failed verification, attempts left--> at stage S; no visit opened.
    def "row 5: a failed round with attempts left opens no visit"() {
        given:
        executor.scripted << completed() << completed()
        builtinRunner.scripted << fail('findingA') << new Verdict.Pass(null, [])

        when:
        run(pipeline(stageOf('build', 3)))

        then:
        persistence.entries[0].state.visit() == FIRST
        persistence.entries[0].state.attempts()*.visit() == [1]
        persistence.entries[1].state.attempts()*.visit() == [1, 1]
    }

    // Row 6: at stage S --round failed verification, attempts exhausted--> parked at S; no visit opened.
    def "row 6: a failed round at the attempt limit escalates in the same visit"() {
        given:
        executor.scripted << completed() << completed()
        builtinRunner.scripted << fail('findingA') << fail('findingB')

        when:
        def outcome = run(pipeline(stageOf('build', 2))) as TaskOutcome.Escalated

        then:
        outcome.report() == new EscalationReport.AttemptsExhausted(2)
        outcome.finalState().visit() == FIRST
        outcome.finalState().attempts()*.visit() == [1, 1]
    }

    // Row 7: at stage S --round stopped, arbiter decided--> at stage S; the asking round is recorded in
    // the visit it ran in, and the decision opens a visit `decided`.
    def "row 7: an arbiter's decision opens a visit decided, the asking round in the visit it ran in"() {
        given:
        def asking = StartStates.at('plan')
                .recordQualityFailure(round(0, AttemptRecord.Result.QUALITY_FAILURE), ExecutorVersions.none())
                .recordConsultedRound(round(1), ExecutorVersions.none())

        when:
        def decided = asking.decided()

        then:
        asking.visit() == FIRST
        asking.attempts()*.visit() == [1, 1]
        decided.visit() == new StageVisit(2, VisitOpening.DECIDED)
        decided.position() == new Position.AtStage('plan')
        decided.attemptsUsed() == 0
        decided.attempts().isEmpty()
        decided.consultsUsed() == 1
        decided.totals() == asking.totals()
    }

    // Row 8: at stage S --round stopped otherwise--> parked at S; no visit opened.
    def "row 8: a stopped round no arbiter answers escalates in the same visit"() {
        given:
        executor.scripted << completed() << asks()
        builtinRunner.scripted << fail('findingA')

        when:
        def outcome = run(pipeline(stageOf('build', 3))) as TaskOutcome.Escalated

        then:
        outcome.report() instanceof EscalationReport.DecisionNeeded
        outcome.finalState().visit() == FIRST
        outcome.finalState().attempts()*.visit() == [1, 1]
    }

    // Row 9: parked at S --human replied--> at stage S, a visit opened `decided`.
    def "row 9: a human reply opens a visit decided at the same stage"() {
        given:
        def parked = StartStates.at('build')
                .recordUnburnedRound(round(0, AttemptRecord.Result.DECISION_NEEDED), ExecutorVersions.none())

        when:
        def decided = parked.decided()

        then:
        decided.visit() == new StageVisit(2, VisitOpening.DECIDED)
        decided.position() == new Position.AtStage('build')
        decided.attempts().isEmpty()
        decided.attemptsUsed() == 0
        decided.executorVersions() == parked.executorVersions()

        and: 'a round of the new visit names it'
        decided.recordQualityFailure(round(0, AttemptRecord.Result.QUALITY_FAILURE), ExecutorVersions.none())
                .attempts()*.visit() == [2]
    }

    // Row 10: parked at S --returned with no reply--> at stage S, a visit opened `resumed`.
    def "row 10: a bare return of an escalated park opens a visit resumed at the same stage"() {
        given:
        def parked = StartStates.at('build')
                .recordQualityFailure(round(0, AttemptRecord.Result.QUALITY_FAILURE), ExecutorVersions.none())
                .recordConsultedRound(round(1), ExecutorVersions.none())

        when:
        def resumed = parked.resumed()

        then:
        resumed.visit() == new StageVisit(2, VisitOpening.RESUMED)
        resumed.position() == new Position.AtStage('build')
        resumed.attemptsUsed() == 0
        resumed.attempts().isEmpty()
        resumed.consultsUsed() == 1
        resumed.totals() == parked.totals()
    }

    // Row 11: awaiting approval of S --approval--> at next stage or pipeline end, a visit opened
    // `approved`; the gate's round keeps the visit it ran in.
    def "row 11: an approval opens a visit approved, at the next stage and at the pipeline end alike"() {
        given:
        def gated = new TaskState(new Position.AwaitingApproval('build'), FIRST, 0, [round(0).inVisit(1)],
        UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0)

        when:
        def approved = gated.approved(definition)

        then:
        approved.position() == next
        approved.visit() == new StageVisit(2, VisitOpening.APPROVED)
        approved.attempts()*.visit() == [1]

        where:
        definition | next
        pipeline(stageOf('build', 3, AdvancementMode.MANUAL), stageOf('test', 3)) | new Position.AtStage('test')
        pipeline(stageOf('build', 3, AdvancementMode.MANUAL)) | new Position.PipelineEnd()
    }

    // Row 12: at stage S --executor could not run, budget spent--> parked at S; no visit opened.
    def "row 12: a round the executor could not finish escalates in the same visit"() {
        given:
        executor.scripted << completed() << failed(failureClass)
        builtinRunner.scripted << fail('findingA')

        when:
        def outcome = run(pipeline(stageOf('build', 3))) as TaskOutcome.Escalated

        then:
        outcome.finalState().visit() == FIRST
        outcome.finalState().attempts()*.visit() == visits

        where:
        failureClass | visits
        ExecutionResult.FailureClass.LIMIT | [1, 1]
        ExecutionResult.FailureClass.INFRASTRUCTURE | [1]
    }

    // Row 13: at stage S --run aborted--> aborted at S; no visit opened.
    def "row 13: an aborted run ends in the same visit"() {
        given:
        executor.scripted << completed()
        builtinRunner.scripted << fail('findingA')
        persistence.failOnCall = 1

        when:
        def outcome = run(pipeline(stageOf('build', 3))) as TaskOutcome.Aborted

        then:
        outcome.finalState().visit() == FIRST
        outcome.finalState().attempts()*.visit() == [1]
    }

    // Row 14: aborted at S --returned with no reply--> at stage S; the state is kept, no visit opened,
    // and the stage's next round runs in the same visit.
    def "row 14: a bare return of an aborted run continues the stage in the same visit"() {
        given:
        def build = stageOf('build', 3)
        executor.scripted << completed()
        builtinRunner.scripted << fail('findingA')
        persistence.failOnCall = 1
        def kept = (run(pipeline(build)) as TaskOutcome.Aborted).finalState()
        persistence.failOnCall = 0

        when:
        executor.scripted << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])
        run(pipeline(build), kept)

        then:
        def resumedCommit = persistence.entries.last().state
        resumedCommit.visit() == FIRST
        resumedCommit.attempts()*.visit() == [1, 1]
    }

    def "the transitions that open no visit carry it: the completion, the pending polls and the start of stage"() {
        given:
        def state = new TaskState(new Position.AtStage('build'), new StageVisit(4, VisitOpening.DECIDED), 1,
                [round(0).inVisit(4)], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 2)

        expect:
        new TaskState(new Position.PipelineEnd(), state.visit(), 0, state.attempts(), UsageSnapshot.EMPTY,
                ExecutorVersions.none(), [], 0).completed().visit() == state.visit()
        state.withPendingPolls([]).visit() == state.visit()
        state.startOfStage().visit() == state.visit()
    }

    def "each opening raises the number of the visit before it by one"() {
        given:
        def state = new TaskState(new Position.AtStage('build'), new StageVisit(4, VisitOpening.DECIDED), 0, [],
        UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0)

        expect:
        state.decided().visit() == new StageVisit(5, VisitOpening.DECIDED)
        state.resumed().visit() == new StageVisit(5, VisitOpening.RESUMED)
        state.recordPassAndAdvance(round(0), BUILD_TEST.findStage('build'), BUILD_TEST, ExecutorVersions.none())
                .visit() == new StageVisit(5, VisitOpening.ADVANCED)
        state.recordPassAndAdvance(round(0), BUILD_TEST.findStage('build'), BUILD_TEST, ExecutorVersions.none())
                .attempts()*.visit() == [4]
    }

    def "a state built without a visit records none, its rounds stamped 0, and its next opening is visit 1"() {
        given:
        def legacy = new TaskState(new Position.AtStage('build'), 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none())

        when:
        def recorded = legacy.recordQualityFailure(round(0, AttemptRecord.Result.QUALITY_FAILURE), ExecutorVersions.none())

        then:
        legacy.visit() == StageVisit.UNRECORDED
        new TaskState(new Position.AtStage('build'), 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 3)
        .visit() == StageVisit.UNRECORDED
        recorded.attempts()*.visit() == [0]
        recorded.decided().visit() == new StageVisit(1, VisitOpening.DECIDED)
    }

    def "the visit numbered 0 is the unrecorded one, and only it"() {
        expect:
        StageVisit.UNRECORDED == new StageVisit(0, VisitOpening.UNRECORDED)
        new StageVisit(3, VisitOpening.RESUMED).number() == 3

        when:
        new StageVisit(number, opening)

        then:
        def refused = thrown(IllegalArgumentException)
        refused.message.startsWith('StageVisit')

        where:
        number | opening
        -1 | VisitOpening.UNRECORDED
        -1 | VisitOpening.STARTED
        0 | VisitOpening.STARTED
        1 | VisitOpening.UNRECORDED
    }

    def "a round record names its visit: unstamped as built, stamped by inVisit, carried by consulted, never below -1"() {
        given:
        def built = round(2)

        expect:
        built.visit() == 0
        built.inVisit(3).visit() == 3
        built.inVisit(3) == new AttemptRecord(built.taskId(), built.stage(), built.roundToken(), 2, built.result(),
                built.startedAt(), built.checkResults(), built.usage(), built.denials(), built.stop(), 3)

        and: 'the consult record of a stamped round keeps its visit'
        def asking = AttemptRecords.of(1, AttemptRecord.Result.DECISION_NEEDED, Instant.EPOCH, [], ExecutorUsage.none(), [],
        new Stop.DecisionNeeded(UntrustedText.agent('which db?'), [UntrustedText.agent('pg')])).inVisit(3)
        asking.consulted(Participants.transform('claude', ExecutorUsage.none()), asking.stop() as Stop.DecisionNeeded)
                .visit() == 3

        and: 'the closed visit of a legacy record is the one number below 0'
        built.inVisit(AttemptRecord.CLOSED_UNRECORDED_VISIT).visit() == -1

        when:
        new AttemptRecord(built.taskId(), built.stage(), built.roundToken(), 2, built.result(), built.startedAt(),
                [], [], [], Stop.none(), -2)

        then:
        def refused = thrown(IllegalArgumentException)
        refused.message == 'AttemptRecord.visit must not be below -1'
    }

    static AttemptRecord failedRound(int n) {
        def check = new CheckResult(new CheckRef(0, UntrustedText.factory('lint')), fail('red'), Duration.ZERO,
                Severity.BLOCKING, [])
        AttemptRecords.of(n, AttemptRecord.Result.QUALITY_FAILURE, Instant.EPOCH, [check], ExecutorUsage.none(), [],
        Stop.none())
    }

    static TaskState inVisit(Position position, StageVisit visit, int used, List<AttemptRecord> rounds, int consults) {
        new TaskState(position, visit, used, rounds, UsageSnapshot.EMPTY, ExecutorVersions.none(), [], consults)
    }

    // D2: the start of a visit is the filter "rounds whose visit number is the state's"; whether the
    // last round passed is not asked (FR3)
    def "startOfStage keeps the rounds of the state's visit and drops those of earlier visits, #shape"() {
        given:
        def state = inVisit(position, new StageVisit(4, VisitOpening.ADVANCED), 2, rounds, 1)

        when:
        def started = state.startOfStage()

        then:
        started.attempts()*.round() == kept
        started.attemptsUsed() == used
        started.consultsUsed() == consults
        started.position() == state.position()
        started.visit() == state.visit()
        started.totals() == state.totals()

        where:
        shape | position | rounds | kept | used | consults
        'a failed round of the closed visit is dropped' | new Position.AtStage('test') | [failedRound(0).inVisit(3)] | [] | 0 | 0
        'a passed round of the current visit is kept' | new Position.AtStage('test') | [round(0).inVisit(4)] | [0] | 2 | 1
        'a gate keeps its own pass' | new Position.AwaitingApproval('test') | [round(0).inVisit(4)] | [0] | 2 | 1
        'an approved gate drops the closed visit\'s pass' | new Position.PipelineEnd() | [round(0).inVisit(3)] | [] | 0 | 0
    }

    def "startOfStage of a state whose rounds are all its visit's returns the state itself"() {
        given:
        def state = inVisit(new Position.AtStage('test'), new StageVisit(4, VisitOpening.ADVANCED), 1,
                [failedRound(0).inVisit(4)], 0)

        expect:
        state.startOfStage().is(state)
        state.startOfStage().startOfStage().is(state)
    }

    // Scenario: git/git-task-persistence / A run that starts on such a state begins the new visit empty
    def "a run from a state in visit 4 whose every round carries visit 3 runs round zero with no prior feedback"() {
        given:
        def state = inVisit(new Position.AtStage('build'), new StageVisit(4, VisitOpening.ADVANCED), 1,
                [failedRound(0).inVisit(3)], 0)
        executor.scripted << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])

        when:
        def outcome = run(pipeline(stageOf('build', 3)), state)

        then:
        executor.requests.size() == 1
        executor.requests[0].attempt() == 0
        executor.requests[0].feedback().isEmpty()
        persistence.entries.last().state.attempts()*.visit() == [4]
        outcome instanceof TaskOutcome.Completed
    }

    // D3, FR4: a legacy record goes through the same filter; the old PASSED rule is the state
    // mapper's legacy read, which stamps the closed visit's rounds, never this one's
    def "startOfStage of a legacy record keeps its rounds of visit 0 and drops those of the closed visit, #shape"() {
        given:
        def legacy = new TaskState(position, 1, rounds, UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 2)

        when:
        def started = legacy.startOfStage()

        then:
        started.attempts()*.round() == kept
        started.attemptsUsed() == used
        started.consultsUsed() == consults
        started.visit() == StageVisit.UNRECORDED
        (started.is(legacy)) == unchanged

        where:
        shape | position | rounds | kept | used | consults | unchanged
        'a pass of visit 0 at a stage is kept' | new Position.AtStage('test') | [failedRound(0), round(1)] | [0, 1] | 1 | 2 | true
        'the closed visit\'s rounds are dropped' | new Position.AtStage('test') | [failedRound(0), round(1)]*.inVisit(AttemptRecord.CLOSED_UNRECORDED_VISIT) | [] | 0 | 0 | false
        'no round, nothing to drop' | new Position.AtStage('test') | [] | [] | 1 | 2 | true
    }
}
