package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.SignalFindings
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.TransitionLimits
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant

/**
 * A passing round's signal a spent limit refuses (row 14 of add-signal-transitions' state table;
 * design D6, D11; FR7, NFR-R2): the round is recorded as passed at its stage, the run ends with the
 * transition-stopped escalation, and a pickup that finds that record and no park after it raises the
 * same escalation, through the same function, running and writing nothing.
 */
class RefusedTransitionSpec extends SignalledPassSpecBase {

    static final RuleRef REVISION = new RuleRef('review', NEEDS_REVISION)

    /** The law whose {@code review} declares each signal of {@code limits} with its own limit, all leading to {@code implement}. */
    static PipelineDefinition limited(Map<String, Integer> limits, TransitionLimits configured = TransitionLimits.DEFAULTS) {
        def review = stage('review')
        def rules = limits.collect { signal, limit ->
            new TransitionRule(new Signal(signal), 'implement', [SignalSource.STAGE] as Set, limit == null ? OptionalInt.empty() : OptionalInt.of(limit), Optional.empty())
        }
        law([
            stage('implement'),
            new StageDefinition(review.name(), review.purpose(), [], [], review.executor(), review.instructionsRef(), review.verify(),
            LIMITS, review.advancement(), false, null, rules, Optional.empty())
        ], [], configured)
    }

    /** Scripts {@code review} giving each signal in turn, {@code implement} passing with none between two of them. */
    void reviewsGive(List<String> signals) {
        passes(signals.withIndex().collectMany { signal, index ->
            index == 0 ? [signal]: [null, signal]
        } as String[])
    }

    // Scenario: pipeline/stage-transitions / The sixth firing of a rule with the default limit parks the task
    def "FR7: the sixth firing of a rule with no limit of its own stops the task at its stage, naming the rule and the limit 5"() {
        given:
        reviewsGive(['needs-revision'] * 6)

        when:
        def outcome = run(LAW, StartStates.at('review'))

        then:
        def stopped = report(outcome)
        stopped.rule() == REVISION
        stopped.reason() == EscalationReport.TransitionStopped.Reason.RULE_LIMIT
        stopped.limit() == 5
        stopped.transitions().size() == 5

        and:
        outcome.finalState().position() == new Position.AtStage('review')
        stagesRun().count('review') == 6
        taken().size() == 5
    }

    // Scenario: pipeline/stage-transitions / The sixteenth transition of a task parks it
    def "FR7: the sixteenth transition of the task stops it, naming the task limit 15, though its rule fires for the first time"() {
        given:
        def signals = [
            'wrong-plan',
            'missing-test',
            'needs-revision'
        ].collectMany {
            [it] * 5
        } + 'unclear'
        reviewsGive(signals)

        when:
        def outcome = run(limited(['wrong-plan': null, 'missing-test': null, 'needs-revision': null, 'unclear': null]), StartStates.at('review'))

        then:
        def stopped = report(outcome)
        stopped.rule() == new RuleRef('review', new Signal('unclear'))
        stopped.reason() == EscalationReport.TransitionStopped.Reason.TASK_LIMIT
        stopped.limit() == 15
        stopped.transitions().size() == 15
        taken().size() == 15
    }

    // Scenario: pipeline/stage-transitions / A rule's own limit overrides the default
    def "FR7: the third firing of a rule that declares limit 2 stops the task, naming the limit 2"() {
        given:
        reviewsGive(['needs-revision'] * 3)

        when:
        def outcome = run(limited(['needs-revision': 2]), StartStates.at('review'))

        then:
        report(outcome).limit() == 2
        report(outcome).reason() == EscalationReport.TransitionStopped.Reason.RULE_LIMIT
        taken().size() == 2
    }

    // Scenario: pipeline/stage-transitions / The report lists the transitions
    def "FR7: the report lists the three transitions taken, each with its rule, its source and its visit"() {
        given:
        reviewsGive([
            'needs-revision',
            'unclear',
            'needs-revision',
            'unclear'
        ])

        when:
        def outcome = run(limited(['needs-revision': null, 'unclear': null], new TransitionLimits(5, 3)), StartStates.at('review'))

        then: 'review is entered in the visits 1, 3, 5 and 7, so its signals open the visits 2, 4 and 6'
        report(outcome).transitions() == [
            signalled(2, 'needs-revision'),
            signalled(4, 'unclear'),
            signalled(6, 'needs-revision')
        ]
    }

    // Scenario: pipeline/stage-engine / A stopped transition is its own escalation
    def "FR7: the refused round is committed as passed with its signal, no attempt burned and nothing moved, then the refusal is announced once"() {
        given: 'a failed round, then a pass whose signal a spent limit refuses'
        def before = onSpentLimit()
        executor.scripted << executor.scripted.first()
        checks.scripted.add(0, new Verdict.Fail([
            new Finding('red', null, null)
        ]))

        when:
        def outcome = run(ONE, before)

        then:
        report(outcome) == new EscalationReport.TransitionStopped(REVISION, EscalationReport.TransitionStopped.Reason.RULE_LIMIT, 1, before.transitions().sinceHumanAct())
        def state = outcome.finalState()
        state.attemptsUsed() == 1
        state.attempts()*.result() == [
            AttemptRecord.Result.QUALITY_FAILURE,
            AttemptRecord.Result.PASSED
        ]
        state.attempts()*.signal() == [
            Optional.empty(),
            Optional.of(NEEDS_REVISION)
        ]
        state.position() == before.position()
        state.visit() == before.visit()
        state.transitions() == before.transitions()

        and: 'the refusal is recorded with the findings the signal carried'
        state.refusedTransition() == Optional.of(BY_REVIEW)

        and: 'one commit per round, the escalated state the last of them'
        persistence.entries.size() == 2
        persistence.entries.last().state == state

        and: 'the refusal follows the commit it was recorded by'
        refused() == [
            new EngineEvent.TransitionRefused('TASK-1', new PositionChoice.Refused(REVISION, PositionChoice.Limit.RULE, 1), SignalSource.STAGE)
        ]
        listener.events.indexOf(refused()[0]) == listener.events.findLastIndexOf {
            it instanceof EngineEvent.AttemptFinished
        } + 1
        taken().isEmpty()
    }

    // Crash window between the round commit and the park: the record alone raises the stop again.
    def "FR7, NFR-R2: a pickup of the refused round's record raises the same escalation, runs nothing, writes nothing and announces nothing, however often it runs"() {
        given:
        def live = run(ONE, onSpentLimit())
        def recorded = persistence.entries.last().state
        def commits = persistence.entries.size()
        executor.requests.clear()
        listener.events.clear()

        when:
        def first = run(ONE, recorded)
        def second = run(ONE, first.finalState())

        then:
        live.report() instanceof EscalationReport.TransitionStopped
        first == live
        second == live
        recorded.refusedTransition() == Optional.of(BY_REVIEW)
        first.finalState().refusedTransition() == recorded.refusedTransition()
        recorded.transitions().task() == 1
        executor.requests.isEmpty()
        persistence.entries.size() == commits
        refused().isEmpty()
    }

    def "FR7: a refused round whose commit did not land aborts the run and announces no refusal"() {
        given:
        def before = onSpentLimit()
        persistence.failOnCall = 1

        when:
        def outcome = run(ONE, before)

        then:
        outcome instanceof TaskOutcome.Aborted
        refused().isEmpty()
    }

    // The refusal is judged by the law of the pickup, as a spent attempt limit is: under a raised limit nothing is refused.
    def "FR7: a pickup under a law that raised the limit is not stopped: the stage runs again from its record"() {
        given:
        run(ONE, onSpentLimit())
        def recorded = persistence.entries.last().state
        executor.requests.clear()
        passes([null] as String[])

        when:
        def outcome = run(limited(['needs-revision': 2]), recorded)

        then:
        outcome instanceof TaskOutcome.Completed
        stagesRun() == ['review']
        executor.requests*.attempt() == [1]

        and: 'the old signal is not followed, and the round that ran removes the refusal'
        taken().isEmpty()
        outcome.finalState().transitions() == recorded.transitions()
        persistence.entries.last().state.refusedTransition().isEmpty()
    }

    def "FR7: under a raised limit the stage may give the signal again, and that round's transition is taken once"() {
        given:
        run(ONE, onSpentLimit())
        def recorded = persistence.entries.last().state
        listener.events.clear()
        passes('needs-revision', null, null)

        when:
        def outcome = run(limited(['needs-revision': 2]), recorded)

        then:
        outcome instanceof TaskOutcome.Completed
        taken().size() == 1
        outcome.finalState().transitions().task() == 2
        outcome.finalState().refusedTransition().isEmpty()
    }

    def "a state refuses nothing when #reason"() {
        expect:
        RefusedTransition.recorded(ONE, state).isEmpty()

        where:
        reason | state
        'no round is recorded' | StartStates.at('review')
        'its last round gave no signal' | StartStates.at('review').recordUnburnedRound(round(null), ExecutorVersions.none())
        'the limit is not spent' | StartStates.at('review').refusing(BY_REVIEW)
        'the signal has no rule at the stage' | StartStates.at('implement').refusing(BY_REVIEW)
        'the task is at a gate, the limit spent' | spent(new Position.AwaitingApproval('review'), StageVisit.first(), Optional.of(BY_REVIEW))
    }

    // The fact is recorded, never inferred: the round's signal alone says nothing about a refusal.
    def "a round that gave a signal at a spent limit is no refusal unless its commit recorded one"() {
        given:
        def recorded = spent(new Position.AtStage('review'), StageVisit.first(), refusal)

        expect:
        recorded.attempts().last().signal() == Optional.of(NEEDS_REVISION)
        RefusedTransition.unfollowed(recorded) == refusal.map { it.reason() }
        RefusedTransition.recorded(ONE, recorded).present == refusal.present

        where:
        refusal << [
            Optional.empty(),
            Optional.of(BY_REVIEW)
        ]
    }

    def "a followed signal is not read as refused, though its rule's limit is spent by it"() {
        given:
        def again = new PipelineDefinition('1', LIMITS, [
            stage('review', ['needs-revision': 'review'])
        ], null, [], [], [], new TransitionLimits(1, 15))
        passes('needs-revision', 'needs-revision')

        when:
        run(again)
        def followed = persistence.entries.first().state

        then: 'the round belongs to the visit that closed, and the task stands in the one its signal opened'
        followed.position() == new Position.AtStage('review')
        followed.attempts().last().signal() == Optional.of(NEEDS_REVISION)
        followed.transitions().task() == 1
        RefusedTransition.recorded(again, followed).isEmpty()
        RefusedTransition.recorded(again, persistence.entries.last().state).present
    }

    /** A state whose last round gave {@code needs-revision}, the one transition of its rule taken. */
    private static TaskState spent(Position position, StageVisit visit, Optional<RefusedSignal> refusal) {
        new TaskState(position, visit, 0, [
            round(NEEDS_REVISION).inVisit(visit.number())
        ], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0,
        TransitionCounts.recorded([
            signalled(3, 'needs-revision')
        ], 1), Optional.empty(), refusal)
    }

    /** What the round's commit records when {@code review}'s signal is refused. */
    static final RefusedSignal BY_REVIEW = new RefusedSignal(new EntryReason(REVISION, SignalSource.STAGE), SignalFindings.TWO)

    /** {@code review}'s one rule has the limit 1. */
    static final PipelineDefinition ONE = limited(['needs-revision': 1])

    /** The task back at {@code review} with its rule's one transition taken; the script is left at a pass giving the signal again. The run that led there ends where its script does. */
    private TaskState onSpentLimit() {
        passes('needs-revision', null)
        run(ONE, StartStates.at('review'))
        def back = persistence.entries.last().state
        persistence.entries.clear()
        listener.events.clear()
        executor.requests.clear()
        executor.scripted.clear()
        checks.scripted.clear()
        passes('needs-revision')
        executor.scripted[0] = withFindings(executor.scripted[0])
        assert back.position() == new Position.AtStage('review') && back.transitions().task() == 1
        back
    }

    private static ExecutionResult withFindings(ExecutionResult plain) {
        new ExecutionResult(new ExecutionResult.Completed(), new ExecutionResult.SignalReply(UntrustedText.subprocess(NEEDS_REVISION.name()), SignalFindings.TWO),
                plain.usage(), plain.trace(), [])
    }

    private static AttemptRecord round(Signal signal) {
        def passed = AttemptRecords.of(0, AttemptRecord.Result.PASSED, Instant.EPOCH, [], ExecutorUsage.none(), [], Stop.none())
        signal == null ? passed : AttemptRecords.signalling(passed, signal)
    }

    private static EscalationReport.TransitionStopped report(TaskOutcome outcome) {
        assert outcome instanceof TaskOutcome.Escalated
        assert outcome.report() instanceof EscalationReport.TransitionStopped
        outcome.report()
    }

    private static StageVisit signalled(int number, String signal) {
        new StageVisit(number, VisitOpening.SIGNALLED, Optional.of(new EntryReason(new RuleRef('review', new Signal(signal)), SignalSource.STAGE)))
    }
}
