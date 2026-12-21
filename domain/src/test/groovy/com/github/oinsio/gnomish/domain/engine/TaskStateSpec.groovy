package com.github.oinsio.gnomish.domain.engine

import static com.github.oinsio.gnomish.domain.engine.fake.PassPipelines.stageOf

import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.PassPipelines
import com.github.oinsio.gnomish.domain.engine.fake.Snapshots
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.Unpriced
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import java.time.Duration
import java.time.Instant
import spock.lang.Specification

/**
 * TaskState: the immutable per-round state of a task — its sealed {@code position},
 * the {@code attemptsUsed} quality failures burned in the current stage, and the
 * {@code attempts} history of all executed rounds of the current stage (design D4).
 * Transition factories build a fresh state and never mutate {@code this}; history
 * resets on advancement (FR14). Implements FR8, FR13, FR14 of add-stage-engine.
 */
class TaskStateSpec extends Specification {

    /** A pipeline whose stage {@code build} is followed by {@code review}. */
    private static final PipelineDefinition BUILD_REVIEW = PassPipelines.auto('build', 'review')

    private static AttemptRecord round(int n) {
        round(n, ExecutorUsage.none())
    }

    /** A round of the fixture identity, opened on a tip of its own, as every branch-mode round is. */
    private static AttemptRecord round(int n, ExecutorUsage usage) {
        AttemptRecords.identified(AttemptRecords.TASK_ID, AttemptRecords.STAGE, token(n), n,
                AttemptRecord.Result.PASSED, Instant.EPOCH, [], usage, [], Stop.none())
    }

    private static RoundToken token(int n) {
        RoundToken.of(String.format('%040x', n + 1))
    }

    // FR8, FR13, FR14: the starting state parks at a named stage with no history
    def "atStart parks at the start stage with zero attempts and empty history"() {
        when: 'a starting state is built for a pipeline'
        def state = TaskState.atStart(AdvancementStartSpec.DEFINITION)

        then: 'it is positioned at the first stage with nothing recorded yet'
        state.position() == new Position.AtStage('plan')
        state.attemptsUsed() == 0
        state.attempts().isEmpty()
    }

    // FR13: a validated attemptsUsed round-trips a specific non-trivial literal
    // (pins requireNonNegative's return against a return-value mutation)
    def "a validated attemptsUsed round-trips the constructed literal"() {
        expect: 'the accessor returns the exact non-zero burn count it was built with'
        StartStates.inFirstVisit(new Position.AtStage('s'), 3, [], UsageSnapshot.EMPTY, ExecutorVersions.none()).attemptsUsed() == 3
    }

    // FR13: an unburned round is appended to history without burning an attempt
    def "recordUnburnedRound appends the round and leaves attemptsUsed and position unchanged"() {
        given: 'a starting state'
        def start = StartStates.at('build')

        when: 'an unburned round is recorded'
        def next = start.recordUnburnedRound(round(0), ExecutorVersions.none())

        then: 'the round is appended in the first visit, the burn count is untouched, the position is held'
        next.attempts() == [round(0).inVisit(1)]
        next.attemptsUsed() == 0
        next.position() == new Position.AtStage('build')
    }

    // FR13: recording an unburned round never mutates the source state
    def "recordUnburnedRound does not mutate the original state"() {
        given: 'a starting state'
        def start = StartStates.at('build')

        when: 'an unburned round is recorded'
        def next = start.recordUnburnedRound(round(0), ExecutorVersions.none())

        then: 'a distinct new state is returned and the original is untouched'
        !next.is(start)
        start.attempts().isEmpty()
        start.attemptsUsed() == 0
    }

    // FR13: a quality-failure round is appended AND burns exactly one attempt
    def "recordQualityFailure appends the round and increments attemptsUsed by one"() {
        given: 'a starting state'
        def start = StartStates.at('build')

        when: 'a quality-failure round is recorded'
        def next = start.recordQualityFailure(round(0), ExecutorVersions.none())

        then: 'the round is appended in the first visit, one attempt is burned, the position is held'
        next.attempts() == [round(0).inVisit(1)]
        next.attemptsUsed() == 1
        next.position() == new Position.AtStage('build')
    }

    // FR13: recording a quality failure never mutates the source state
    def "recordQualityFailure does not mutate the original state"() {
        given: 'a starting state'
        def start = StartStates.at('build')

        when: 'a quality-failure round is recorded'
        def next = start.recordQualityFailure(round(0), ExecutorVersions.none())

        then: 'a distinct new state is returned and the original is untouched'
        !next.is(start)
        start.attempts().isEmpty()
        start.attemptsUsed() == 0
    }

    // FR13, D4: rounds accumulate in order; attempts counts all rounds while
    // attemptsUsed counts only the quality failures (the deliberate divergence)
    def "a mix of unburned and quality-failure rounds diverges attempts from attemptsUsed"() {
        given: 'a starting state'
        def start = StartStates.at('build')

        when: 'unburned and quality-failure rounds are interleaved'
        def state = start
                .recordUnburnedRound(round(0), ExecutorVersions.none())
                .recordQualityFailure(round(1), ExecutorVersions.none())
                .recordUnburnedRound(round(2), ExecutorVersions.none())
                .recordQualityFailure(round(3), ExecutorVersions.none())

        then: 'every executed round is recorded, in order, in the first visit'
        state.attempts() == [
            round(0).inVisit(1),
            round(1).inVisit(1),
            round(2).inVisit(1),
            round(3).inVisit(1)
        ]
        state.attempts().size() == 4

        and: 'only the two quality failures are burned'
        state.attemptsUsed() == 2
    }

    // FR8, FR14: a pass to the next stage moves the position, and the next stage starts its history empty
    // Scenario: git/git-task-persistence / History of past stages lives in git
    def "a pass to the next stage moves the position, and the next stage starts with no rounds and no burn"() {
        given: 'a state with recorded rounds and a burned attempt'
        def state = StartStates.at('build')
                .recordQualityFailure(round(0), ExecutorVersions.none())
                .recordUnburnedRound(round(1), ExecutorVersions.none())

        when: 'the stage passes and the next stage starts'
        def advanced = state.recordPassAndAdvance(round(2), stageOf(BUILD_REVIEW, 'build'), BUILD_REVIEW,
                ExecutorVersions.none()).startOfStage()

        then: 'the position moves and the current-stage history is cleared'
        advanced.position() == new Position.AtStage('review')
        advanced.attempts().isEmpty()
        advanced.attemptsUsed() == 0
    }

    // FR5, FR6, D6 of model-task-run-aggregate: the state a completed run ends with — the pass commit
    // at the pipeline end with every stage-scoped field dropped, the visit, totals and pin carried
    def "completed drops the passing round, the burn, the consults and the pending polls at the pipeline end"() {
        given: 'a pass commit at the pipeline end, as the pass transition records it, with a stale burn and polls'
        def recorded = new TaskState(new Position.PipelineEnd(), new StageVisit(3, VisitOpening.ADVANCED), 2,
                [round(0).inVisit(3)], UsageFold.foldAll([round(0)]), ExecutorVersions.none(), [], 1)
                .withPendingPolls(TaskStatePendingPollsSpec.POLLS)

        when:
        def completed = recorded.completed()

        then:
        completed == new TaskState(new Position.PipelineEnd(), new StageVisit(3, VisitOpening.ADVANCED), 0, [],
        recorded.totals(), recorded.executorVersions(), [], 0)
    }

    // D6 of model-task-run-aggregate: completion is no move — a state short of the pipeline end is refused
    def "completed refuses a state #where"() {
        when:
        state.completed()

        then:
        def e = thrown(IllegalStateException)
        e.message == 'TaskState.completed: the position is not the pipeline end'

        where:
        where | state
        'at a stage' | StartStates.at('build')
        'at a gate' | StartStates.inFirstVisit(new Position.AwaitingApproval('build'), 0, [], UsageSnapshot.EMPTY,
        ExecutorVersions.none())
    }

    // FR4 of harden-task-branch-contract: the state a decision or a bare return resumes into — the
    // answered stage starts its attempt budget over, in place, without restarting the task. One
    // formula per event, one home: the callers hand exactly this to the repository, so the reset
    // rides the decision's or the resumed write's own commit (FR6 of model-task-run-aggregate).
    def "#transition clears the burn in place, keeping the position and the cumulative totals"() {
        given: 'an exhausted stage with recorded rounds and cumulative usage'
        def state = StartStates.at('build')
                .recordQualityFailure(round(0), ExecutorVersions.none())
                .recordQualityFailure(round(1), ExecutorVersions.none())

        when: 'the human answer resumes it'
        def reset = state."$transition"()

        then: 'nothing is burned and the current-stage history is cleared'
        reset.attemptsUsed() == 0
        reset.attempts().isEmpty()

        and: 'the task stays exactly where it was — a decision resumes a stage, it does not advance one'
        reset.position() == state.position()

        and: 'the whole-task usage aggregate survives the reset'
        reset.totals() == state.totals()

        where:
        transition << ['decided', 'resumed']
    }

    // FR4 of harden-task-branch-contract: a pass and the advancement it implies are one value, so
    // they can be one commit — and the passing round stays in it, since that commit is the only
    // place it is ever recorded.
    def "recordPassAndAdvance moves the position and keeps the passing round in the same state"() {
        given: 'a stage that failed once before passing'
        def state = StartStates.at('build').recordQualityFailure(round(0), ExecutorVersions.none())

        when: 'the passing round is recorded with the advance it implies'
        def passed = state.recordPassAndAdvance(round(1), stageOf(BUILD_REVIEW, 'build'), BUILD_REVIEW,
                ExecutorVersions.none())

        then: 'the position is already the next stage and nothing is burned there'
        passed.position() == new Position.AtStage('review')
        passed.attemptsUsed() == 0

        and: 'the passing round is recorded in that same state, after the round it followed'
        passed.attempts()*.round() == [0, 1]

        and: 'its usage is folded into the cumulative totals'
        passed.totals() == UsageFold.fold(state.totals(), round(1))
    }

    // Rows 2, 3 and 4 of model-task-run-aggregate's state table (D6; FR5, FR6): the pass transition
    // takes the stage that passed and the pipeline, and the position it records is the one
    // Advancement chooses for them; no caller hands it a position.
    def "the pass of a stage records the position Advancement chooses for it: #row"() {
        given:
        def state = StartStates.at(passing)
        def stage = stageOf(definition, passing)

        when:
        def passed = state.recordPassAndAdvance(round(0), stage, definition, ExecutorVersions.none())

        then: 'the position is the one Advancement chooses after the stage'
        passed.position() == expected
        passed.position() == Advancement.positionAfter(definition, stage)

        and: 'a pass to a stage opens the next visit, any other pass keeps the closed one'
        passed.visit() == visit

        and: 'the counters restart and the passing round is recorded under the visit it closes'
        passed.attemptsUsed() == 0
        passed.consultsUsed() == 0
        passed.attempts()*.round() == [0]
        passed.attempts()*.visit() == [1]

        where:
        row | definition | passing || expected | visit
        'row 2, auto, not last' | PassPipelines.auto('build', 'test') | 'build' || new Position.AtStage('test') | new StageVisit(2, VisitOpening.ADVANCED)
        'row 3, auto, last' | PassPipelines.auto('build', 'test') | 'test' || new Position.PipelineEnd() | StageVisit.first()
        'row 4, manual' | PassPipelines.gated('release') | 'release' || new Position.AwaitingApproval('release') | StageVisit.first()
    }

    // FR13: the attempts list is defensively copied from the constructor source
    def "the attempts list is defensively copied from the source"() {
        given: 'a mutable source list'
        def source = [round(0)]

        when: 'a state is created and the source is then mutated'
        def state = StartStates.inFirstVisit(new Position.AtStage('build'), 0, source, UsageSnapshot.EMPTY, ExecutorVersions.none())
        source.add(round(1))

        then: 'the state keeps the snapshot taken at construction'
        state.attempts().size() == 1
    }

    // FR13: the exposed attempts list is unmodifiable
    def "the exposed attempts list is unmodifiable"() {
        given: 'a state carrying one round'
        def state = StartStates.inFirstVisit(new Position.AtStage('build'), 0, [round(0)], UsageSnapshot.EMPTY, ExecutorVersions.none())

        when: 'a caller tries to mutate the exposed list'
        state.attempts().add(round(1))

        then: 'the mutation is rejected'
        thrown(UnsupportedOperationException)
    }

    // FR13: a burn count cannot be negative — a negative attemptsUsed is rejected
    def "a negative attemptsUsed is rejected with the component named"() {
        when: 'a state is created with a negative burn count'
        StartStates.inFirstVisit(new Position.AtStage('build'), attemptsUsed, [], UsageSnapshot.EMPTY, ExecutorVersions.none())

        then: 'construction fails and the message names the component'
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('TaskState.attemptsUsed')

        where:
        attemptsUsed << [-1, -10, -100]
    }

    // FR8, FR13, FR14: TaskState is inert value data compared by content
    def "task states with the same components are equal values"() {
        expect: 'two independently constructed states with equal components are equal'
        StartStates.inFirstVisit(new Position.AtStage('build'), 1, [round(0)], UsageSnapshot.EMPTY, ExecutorVersions.none()) ==
        StartStates.inFirstVisit(new Position.AtStage('build'), 1, [round(0)], UsageSnapshot.EMPTY, ExecutorVersions.none())

        and: 'a differing burn count makes them unequal'
        StartStates.inFirstVisit(new Position.AtStage('build'), 1, [round(0)], UsageSnapshot.EMPTY, ExecutorVersions.none()) !=
        StartStates.inFirstVisit(new Position.AtStage('build'), 2, [round(0)], UsageSnapshot.EMPTY, ExecutorVersions.none())
    }

    private static ExecutorUsage usage(long wallSecs, long tokensIn, long tokensOut, String tool, int calls) {
        new ExecutorUsage(
                Duration.ofSeconds(wallSecs),
                [
                    new ToolUsage(tool, calls, Duration.ofMillis(calls * 10L))
                ],
                Unpriced.of(['model-a': new TokenUsage(tokensIn, tokensOut, 0, 0)]))
    }

    // FR13, NFR-C1, D5: a fresh stage-start state carries the empty snapshot (nothing recorded yet)
    def "atStart totals are the empty snapshot"() {
        expect: 'the starting totals know nothing'
        TaskState.atStart(AdvancementStartSpec.DEFINITION).totals() == UsageSnapshot.EMPTY
    }

    // FR13, D5; FR17 of define-executor-contract: each round writer folds its round through the fold
    def "#writer folds the round's usage into the totals through the one fold"() {
        given: 'a starting state and a round carrying usage'
        def start = StartStates.at('build')
        def recorded = round(0, usage(5, 100, 20, 'read', 2))

        when: 'the round is recorded'
        def next = write(start, recorded)

        then: 'the totals are the fold of that round'
        next.totals() == UsageFold.fold(UsageSnapshot.EMPTY, recorded)
        next.totals().byRole() == [(ExecutorRole.TRANSFORM): ['model-a': new TokenUsage(100L, 20L, 0L, 0L)]]
        next.totals().rounds() == 1
        next.totals().through() == token(0)

        where:
        writer | write
        'recordUnburnedRound' | { TaskState s, AttemptRecord r ->
            s.recordUnburnedRound(r, ExecutorVersions.none())
        }
        'recordQualityFailure' | { TaskState s, AttemptRecord r ->
            s.recordQualityFailure(r, ExecutorVersions.none())
        }
        'recordPassAndAdvance' | { TaskState s, AttemptRecord r ->
            s.recordPassAndAdvance(r, stageOf(BUILD_REVIEW, 'build'), BUILD_REVIEW, ExecutorVersions.none())
        }
    }

    // FR17 of define-executor-contract: a round with no participant entry is refused by every writer
    def "a round with no usage entry is refused"() {
        given:
        def empty = AttemptRecords.of(0, AttemptRecord.Result.PASSED, Instant.EPOCH, [], [], [], Stop.none())

        when:
        StartStates.at('build').recordUnburnedRound(empty, ExecutorVersions.none())

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('no usage entry')
    }

    // FR13, NFR-C1, D5: totals accumulate across several recorded rounds
    def "totals accumulate across a sequence of recorded rounds"() {
        when: 'three rounds each report usage'
        def state = StartStates.at('build')
                .recordUnburnedRound(round(0, usage(5, 100, 20, 'read', 2)), ExecutorVersions.none())
                .recordQualityFailure(round(1, usage(2, 40, 5, 'read', 3)), ExecutorVersions.none())
                .recordUnburnedRound(round(2, usage(1, 10, 1, 'edit', 4)), ExecutorVersions.none())

        then: 'tokens are summed, three rounds folded, the last token named'
        state.totals().byRole() == [(ExecutorRole.TRANSFORM): ['model-a': new TokenUsage(150L, 26L, 0L, 0L)]]
        state.totals().rounds() == 3
        state.totals().through() == token(2)
    }

    // FR13, NFR-C1, D5: "Cumulative totals survive advancement" — the next stage's start resets
    // attempts and attemptsUsed but PRESERVES the whole-task snapshot accumulated so far
    // Scenario: pipeline/stage-engine / Cumulative totals survive advancement
    def "the next stage starts with no history but the cumulative totals preserved"() {
        given: 'a stage that failed once and then passed, the pass advancing the position'
        def state = StartStates.at('build')
                .recordQualityFailure(round(0, usage(5, 100, 20, 'read', 2)), ExecutorVersions.none())
                .recordPassAndAdvance(round(1, usage(1, 10, 1, 'edit', 4)), stageOf(BUILD_REVIEW, 'build'), BUILD_REVIEW,
                ExecutorVersions.none())
        def totalsBefore = state.totals()

        when: 'the next stage starts'
        def advanced = state.startOfStage()

        then: 'the current-stage history and burn count reset'
        advanced.attempts().isEmpty()
        advanced.attemptsUsed() == 0

        and: 'the snapshot survives unchanged, still including the passed stage and naming its last round'
        advanced.totals() == totalsBefore
        advanced.totals().byRole() == [(ExecutorRole.TRANSFORM): ['model-a': new TokenUsage(110L, 21L, 0L, 0L)]]
        advanced.totals().through() == token(1)
    }

    // FR13, NFR-C1, D5: totals participate in value equality
    def "totals participate in value equality"() {
        given:
        def snapshot = Snapshots.executed(['model-a': new TokenUsage(100, 20, 0, 0)])

        expect: 'states differing only in totals are unequal'
        StartStates.inFirstVisit(new Position.AtStage('build'), 0, [], snapshot, ExecutorVersions.none()) !=
        StartStates.at('build')

        and: 'states with equal totals are equal'
        StartStates.inFirstVisit(new Position.AtStage('build'), 0, [], snapshot, ExecutorVersions.none()) ==
        StartStates.inFirstVisit(new Position.AtStage('build'), 0, [], Snapshots.executed(['model-a': new TokenUsage(100, 20, 0, 0)]), ExecutorVersions.none())
    }

    // FR7, D7 of model-task-run-aggregate: the one rule of attempt exhaustion — the burned
    //      quality failures have reached the resolved limit; below it the stage may run a round
    def "attemptsExhausted is true once attemptsUsed reaches the limit"() {
        expect:
        StartStates.inFirstVisit(new Position.AtStage('build'), used, [], UsageSnapshot.EMPTY, ExecutorVersions.none())
        .attemptsExhausted(limit) == exhausted

        where:
        used | limit || exhausted
        0 | 1 || false
        1 | 2 || false
        2 | 2 || true
        3 | 2 || true
        0 | 0 || true
    }
}
