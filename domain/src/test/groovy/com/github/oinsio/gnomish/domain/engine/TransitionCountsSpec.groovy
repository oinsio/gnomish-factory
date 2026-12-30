package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.Replies
import com.github.oinsio.gnomish.domain.engine.fake.SignalledVisits
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageExit
import com.github.oinsio.gnomish.domain.pipeline.TransitionLimits
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * The transition counts of {@link TaskState} and the visit a signal opens (design D6, D7 of
 * add-signal-transitions): one feature per row 13, 17, 19, 21 and 22 of that change's state table,
 * one per reset (a reply, a bare return, an approval) and the arbiter's decision that resets
 * nothing, then the counts value itself. Rows 17 to 22 are driven through {@link TaskRun#handle},
 * the one place a lifecycle event is decided; row 13 through the pass transition the engine calls.
 *
 * <p>Whether a limit stops a transition (rows 14 and 18) is {@code Advancement}'s answer, asserted
 * in {@code AdvancementSignalSpec}; the counts of an approval that follows a pending signal (row 21's pending
 * branch) in {@code TaskStatePendingSignalSpec}, and the reply at a gate that opens with no signal, or
 * with a mistyped one (rows 21 and 23), in {@code GateReplySpec}: none is asserted here.
 *
 * <p>Implements FR6, FR7, FR8 of add-signal-transitions (task 3.1).
 */
class TransitionCountsSpec extends Specification {

    static final AutonomyLimits LIMITS = new AutonomyLimits(3)
    static final TaskContext CONTEXT = new TaskContext('TASK-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), [])
    static final EscalationReport QUESTION = EscalationKindSpec.SAMPLES[EscalationReport.DecisionNeeded]

    static final Signal NEEDS_REVISION = new Signal('needs-revision')
    static final Signal REPLAN = new Signal('replan')
    static final Signal PLAN_INVALID = new Signal('plan-invalid')
    static final Signal AGAIN = new Signal('again')

    static final RuleRef REVIEW_REVISION = new RuleRef('review', NEEDS_REVISION)
    static final RuleRef REVIEW_REPLAN = new RuleRef('review', REPLAN)
    static final RuleRef GATE_PLAN_INVALID = new RuleRef('review-plan', PLAN_INVALID)
    static final RuleRef SIDE_AGAIN = new RuleRef('revise-plan', AGAIN)

    static StageDefinition stage(String name, AdvancementMode mode, List<TransitionRule> rules = [], StageExit exit = null) {
        new StageDefinition(name, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [], LIMITS, mode, false, null, rules, Optional.ofNullable(exit))
    }

    static TransitionRule rule(Signal signal, String target, Set<SignalSource> sources) {
        new TransitionRule(signal, target, sources, OptionalInt.empty(), sources.contains(SignalSource.ARBITER) ? Optional.of('choose ' + signal.name()) : Optional.empty())
    }

    /**
     * plan, review-plan (a gate), implement, review on the main line; review gives needs-revision to
     * implement (any source) and replan to plan (the arbiter only); the gate gives plan-invalid to
     * the side stage revise-plan (a human only), whose again leads back to plan (a human only).
     */
    static final PipelineDefinition LAW = new PipelineDefinition('1', LIMITS, [
        stage('plan', AdvancementMode.AUTO),
        stage('review-plan', AdvancementMode.MANUAL, [
            rule(PLAN_INVALID, 'revise-plan', [SignalSource.HUMAN] as Set)
        ]),
        stage('implement', AdvancementMode.AUTO),
        stage('review', AdvancementMode.AUTO, [
            rule(NEEDS_REVISION, 'implement', [
                SignalSource.STAGE,
                SignalSource.ARBITER,
                SignalSource.HUMAN
            ] as Set),
            rule(REPLAN, 'plan', [SignalSource.ARBITER] as Set)
        ])
    ], null, [], [], [
        stage('revise-plan', AdvancementMode.AUTO, [
            rule(AGAIN, 'plan', [SignalSource.HUMAN] as Set)
        ], new StageExit.ToStage('plan'))
    ], TransitionLimits.DEFAULTS)

    /**
     * Counts whose transitions since the last human act are {@code perRule}'s, in its order, each
     * given by the stage and opening the visits numbered up from {@code firstVisit}.
     */
    static TransitionCounts taken(Map<RuleRef, Integer> perRule, int lifetime, int firstVisit = 1) {
        def visits = []
        perRule.each { rule, count ->
            count.times {
                visits << new StageVisit(firstVisit + visits.size(), VisitOpening.SIGNALLED, Optional.of(new EntryReason(rule, SignalSource.STAGE)))
            }
        }
        TransitionCounts.recorded(visits, lifetime)
    }

    /** The visit {@code number} opened by a transition of {@code rule} that {@code source} gave. */
    static StageVisit opened(int number, RuleRef rule, SignalSource source = SignalSource.STAGE) {
        SignalledVisits.opened(number, rule, source)
    }

    /** Two transitions of review's needs-revision (visits 1 and 2) and one of the gate's rule (visit 3) since the last human act; four in the task's life. */
    static final TransitionCounts EARLIER = taken([(REVIEW_REVISION): 2, (GATE_PLAN_INVALID): 1], 4)

    /** A state at {@code position} in visit 4 with an attempt burned, a consult counted and {@link #EARLIER}'s counts. */
    static TaskState at(Position position, TransitionCounts counts = EARLIER) {
        new TaskState(position, new StageVisit(4, VisitOpening.ADVANCED), 1, [], UsageSnapshot.EMPTY,
        ExecutorVersions.none(), [], 1, counts)
    }

    static TaskRun parked(TaskState state) {
        new TaskRun(CONTEXT, state, new RecordedOutcome.Escalated(QUESTION), QUESTION, true)
    }

    static TaskRun live(TaskState state) {
        new TaskRun(CONTEXT, state, null, null, false)
    }

    static Decision decision(Signal signal) {
        new Decision('do it', null, 'alice', null, null, DecisionScope.TASK, null, Optional.ofNullable(signal))
    }

    static AttemptRecord passed() {
        AttemptRecords.of(0, AttemptRecord.Result.PASSED, Instant.EPOCH, [], ExecutorUsage.none(), [], Stop.none())
    }

    static TaskState applied(RunChange change) {
        (change as RunChange.Applied).run().state()
    }

    // --- Row 13: at stage S --round passed with a signal, auto, the rule holds--> at the rule's target ---

    def "row 13: a passing round with a signal records the round, opens a signalled visit at the target and raises the counts"() {
        given:
        def review = LAW.findStage('review')

        when:
        def next = at(new Position.AtStage('review')).recordPassAndAdvance(AttemptRecords.signalling(passed(), NEEDS_REVISION), review, LAW, ExecutorVersions.none())

        then: 'the position is the rule target, in a visit opened signalled naming the rule and the source stage'
        next.position() == new Position.AtStage('implement')
        next.visit() == new StageVisit(5, VisitOpening.SIGNALLED, Optional.of(new EntryReason(REVIEW_REVISION, SignalSource.STAGE)))

        and: 'the rule count, the task count and the lifetime total are raised by one, the other rule kept'
        next.transitions().ofRule(REVIEW_REVISION) == 3
        next.transitions().ofRule(GATE_PLAN_INVALID) == 1
        next.transitions().task() == 4
        next.transitions().lifetime() == 5

        and: 'the round is recorded under the visit it closes, the counters start over at the target'
        next.attempts()*.visit() == [4]
        next.attempts()*.result() == [AttemptRecord.Result.PASSED]
        next.attemptsUsed() == 0
        next.consultsUsed() == 0
    }

    def "row 13: a signal no rule allows the stage to give is refused: #why"() {
        when:
        at(new Position.AtStage(stage)).recordPassAndAdvance(AttemptRecords.signalling(passed(), signal), LAW.findStage(stage), LAW, ExecutorVersions.none())

        then:
        thrown(IllegalArgumentException)

        where:
        why | stage | signal
        'the rule allows only the arbiter' | 'review' | REPLAN
        'the stage declares no rule for it' | 'review' | PLAN_INVALID
        'the stage declares no rule at all' | 'plan' | NEEDS_REVISION
    }

    def "row 15: a signalled pass of a manual stage counts no transition: it waits at its gate"() {
        when:
        def next = at(new Position.AtStage('review-plan')).recordPassAndAdvance(AttemptRecords.signalling(passed(), PLAN_INVALID), LAW.findStage('review-plan'), LAW, ExecutorVersions.none())

        then:
        next.position() == new Position.AwaitingApproval('review-plan')
        next.visit().number() == 4
        next.transitions() == EARLIER
    }

    // --- Row 17: at stage S --round stopped, the arbiter chose a rule's option, the rule holds--> at the target ---

    def "row 17: an arbiter's decision with a signal records the decision, opens a signalled visit and raises the counts with no reset"() {
        given:
        def decided = decision(REPLAN)

        when:
        def change = live(at(new Position.AtStage('review'))).handle(new RunCommand.ArbiterDecided(decided, LAW))

        then:
        def run = (change as RunChange.Applied).run()
        run.context() == CONTEXT.withDecision(decided)
        run.outcome() == null
        run.state().position() == new Position.AtStage('plan')
        run.state().visit() == new StageVisit(5, VisitOpening.SIGNALLED, Optional.of(new EntryReason(REVIEW_REPLAN, SignalSource.ARBITER)), OptionalInt.of(1))

        and: 'the earlier counts are kept and the new rule counts one'
        run.state().transitions().ofRule(REVIEW_REVISION) == 2
        run.state().transitions().ofRule(REVIEW_REPLAN) == 1
        run.state().transitions().task() == 4
        run.state().transitions().lifetime() == 5
        run.state().attemptsUsed() == 0
        run.state().attempts().isEmpty()
        run.state().consultsUsed() == 0
    }

    // Scenario: pipeline/stage-transitions / An arbiter's decision resets nothing
    def "row 7: an arbiter's decision with no signal, or one the rule does not give the arbiter, is an ordinary decision that resets nothing"() {
        given:
        def state = at(new Position.AtStage(stage))

        when:
        def next = applied(live(state).handle(new RunCommand.ArbiterDecided(decision(signal), LAW)))

        then:
        next == state.decided()
        next.visit() == new StageVisit(5, VisitOpening.DECIDED)
        next.transitions() == EARLIER
        next.transitions().ofRule(REVIEW_REVISION) == 2

        where:
        stage | signal
        'review' | null
        'review' | AGAIN
        'plan' | NEEDS_REVISION
        'revise-plan' | AGAIN
    }

    // --- Row 19: parked at S --a human replied `Signal: <name>`, a rule allows human--> at the target ---

    def "row 19: a reply with a signal on a park records the decision, clears the outcome, resets the counts and raises them"() {
        given:
        def reply = decision(NEEDS_REVISION)

        when:
        def change = parked(at(new Position.AtStage('review'))).handle(Replies.returned(reply, LAW))

        then:
        change == new RunChange.Applied(new TaskRun(CONTEXT.withDecision(reply),
                at(new Position.AtStage('review')).signalled(new PositionChoice.Chosen(new Position.AtStage('implement'), new EntryReason(REVIEW_REVISION, SignalSource.HUMAN)), 1),
                null, QUESTION, false))
        def state = applied(change)
        state.position() == new Position.AtStage('implement')
        state.visit() == new StageVisit(5, VisitOpening.SIGNALLED, Optional.of(new EntryReason(REVIEW_REVISION, SignalSource.HUMAN)), OptionalInt.of(1))

        and: 'the working counts start over from the reset: the rule and the task count one, the lifetime total is raised'
        state.transitions().ofRule(REVIEW_REVISION) == 1
        state.transitions().ofRule(GATE_PLAN_INVALID) == 0
        state.transitions().task() == 1
        state.transitions().lifetime() == 5
    }

    def "row 19: a reply at a side stage follows the side stage's rule"() {
        when:
        def state = applied(parked(at(new Position.AtStage('revise-plan'))).handle(Replies.returned(decision(AGAIN), LAW)))

        then:
        state.position() == new Position.AtStage('plan')
        state.visit().reason() == Optional.of(new EntryReason(SIDE_AGAIN, SignalSource.HUMAN))
        state.transitions().perRule() == [(SIDE_AGAIN): 1]
    }

    def "row 9: a reply whose signal has no rule for a human at the stage is an ordinary decision: #why"() {
        given:
        def state = at(position)

        when:
        def next = applied(parked(state).handle(Replies.returned(decision(signal), LAW)))

        then:
        next == state.humanDecided()
        next.visit() == new StageVisit(5, VisitOpening.DECIDED)
        next.position() == position

        where:
        why | position | signal
        'the rule allows only the arbiter' | new Position.AtStage('review') | REPLAN
        'the stage declares no rule for it' | new Position.AtStage('review') | AGAIN
        'the stage is not declared' | new Position.AtStage('gone') | NEEDS_REVISION
        'the pipeline end has no rule' | new Position.PipelineEnd() | NEEDS_REVISION
    }

    // --- Row 21: awaiting approval of S --approval--> the exit, the counts reset ---

    def "row 21: an approval resets the working counts and keeps the lifetime total"() {
        given:
        def gate = new Position.AwaitingApproval('review-plan')

        when:
        def state = applied(new TaskRun(CONTEXT, at(gate), new RecordedOutcome.Paused('review-plan'), null, true)
                .handle(new RunCommand.Approve(gate, LAW)))

        then:
        state.position() == new Position.AtStage('implement')
        state.visit() == new StageVisit(5, VisitOpening.APPROVED)
        state.transitions() == TransitionCounts.recorded([], 4)
    }

    // --- Row 22: awaiting approval of S --a reply `Signal: <name>`, a rule allows human--> at the target ---

    def "row 22: a reply with a signal at a gate records the decision, resets the counts and raises them at the rule's target"() {
        given:
        def reply = decision(PLAN_INVALID)
        def gated = new TaskRun(CONTEXT, at(new Position.AwaitingApproval('review-plan')), new RecordedOutcome.Paused('review-plan'), null, true)

        when:
        def change = gated.handle(Replies.returned(reply, LAW))

        then:
        def run = (change as RunChange.Applied).run()
        run.context() == CONTEXT.withDecision(reply)
        run.outcome() == null
        !run.trackerWriteOwed()
        run.state().position() == new Position.AtStage('revise-plan')
        run.state().visit() == new StageVisit(5, VisitOpening.SIGNALLED, Optional.of(new EntryReason(GATE_PLAN_INVALID, SignalSource.HUMAN)), OptionalInt.of(1))
        run.state().transitions() == TransitionCounts.recorded([
            opened(5, GATE_PLAN_INVALID, SignalSource.HUMAN)
        ], 5)
    }

    // --- The three resets of a human act, and the lifetime total ---

    def "a reply with no signal resets the working counts and keeps the lifetime total (row 9)"() {
        when:
        def state = applied(parked(at(new Position.AtStage('review'))).handle(Replies.returned(decision(null), LAW)))

        then:
        state.visit() == new StageVisit(5, VisitOpening.DECIDED)
        state.transitions() == TransitionCounts.recorded([], 4)
    }

    def "a bare return of a #kind park resets the working counts and keeps the lifetime total (row 10)"() {
        given:
        def stopped = new TaskRun(CONTEXT, at(new Position.AtStage('review')), new RecordedOutcome.Escalated(report), null, true)

        when:
        def state = applied(stopped.handle(new RunCommand.ReturnWithoutReply()))

        then:
        state.visit() == new StageVisit(5, VisitOpening.RESUMED)
        state.transitions() == TransitionCounts.recorded([], 4)

        where: 'every kind that leaves no question open'
        report << EscalationKindSpec.SAMPLES.values().findAll {
            !TaskRun.replyRequired(it)
        }
        kind = report.class.simpleName
    }

    // Scenario: pipeline/stage-transitions / A return of an aborted task resets nothing
    def "a bare return of an abort continues from the state as recorded, its counts included (row 14)"() {
        given:
        def state = at(new Position.AtStage('review'))
        def aborted = new TaskRun(CONTEXT, state, new RecordedOutcome.Aborted('TASK-1/review/0', UntrustedText.subprocess('disk full')), null, false)

        expect:
        def next = applied(aborted.handle(new RunCommand.ReturnWithoutReply()))
        next == state
        next.visit() == state.visit()
        next.transitions().ofRule(REVIEW_REVISION) == 2
    }

    // Scenario: pipeline/stage-transitions / The lifetime total survives the reset
    def "six transitions before a reply and one after it make a lifetime total of seven: the one after is given by #source"() {
        given: 'six stage signals of review, under a rule limit that lets them all through'
        def roomy = new PipelineDefinition('1', LIMITS, LAW.stages(), null, [], [], LAW.sideStages(), new TransitionLimits(10, 15))
        def state = at(new Position.AtStage('review'), TransitionCounts.none())
        6.times {
            state = backAtReview(signalledPass(state, roomy))
        }
        assert state.transitions().ofRule(REVIEW_REVISION) == 6

        when: 'a human replies'
        state = applied(parked(state).handle(Replies.returned(decision(replied), LAW)))

        then: 'a plain reply leaves the working counts at zero, a reply with a signal at its own transition'
        state.transitions().task() == counted
        state.transitions().lifetime() == 6 + counted

        when: 'the rule fires again when the reply itself gave no signal'
        if (replied == null) {
            state = signalledPass(state, roomy)
        }

        then:
        state.transitions().ofRule(REVIEW_REVISION) == 1
        state.transitions().task() == 1
        state.transitions().lifetime() == 7

        where:
        source | replied || counted
        'the next round' | null || 0
        'the reply itself' | NEEDS_REVISION || 1
    }

    /** A round of review that passes with needs-revision. */
    private static TaskState signalledPass(TaskState state, PipelineDefinition law) {
        state.recordPassAndAdvance(AttemptRecords.signalling(passed(), NEEDS_REVISION), law.findStage('review'), law, ExecutorVersions.none())
    }

    /** The task back at review after the work of implement, its visit and its counts kept. */
    private static TaskState backAtReview(TaskState state) {
        new TaskState(new Position.AtStage('review'), state.visit(), 0, [], UsageSnapshot.EMPTY,
        ExecutorVersions.none(), [], 0, state.transitions())
    }

    // --- The counts value ---

    def "no counts: every count is zero"() {
        expect:
        TransitionCounts.none().perRule() == [:]
        TransitionCounts.none().ofRule(REVIEW_REVISION) == 0
        TransitionCounts.none().task() == 0
        TransitionCounts.none().lifetime() == 0
        TransitionCounts.none() == TransitionCounts.recorded([], 0)
    }

    def "a started task and a state built with no counts take no transition"() {
        expect:
        TaskState.atStart(LAW).transitions() == TransitionCounts.none()
        new TaskState(new Position.AtStage('plan'), StageVisit.first(), 0, [], UsageSnapshot.EMPTY,
        ExecutorVersions.none(), [], 0).transitions() == TransitionCounts.none()
    }

    def "recorded counts read back as recorded"() {
        when:
        def counts = TransitionCounts.recorded([
            opened(1, REVIEW_REVISION),
            opened(2, REVIEW_REVISION),
            opened(3, GATE_PLAN_INVALID)
        ], 4)

        then:
        counts.ofRule(REVIEW_REVISION) == 2
        counts.ofRule(GATE_PLAN_INVALID) == 1
        counts.ofRule(REVIEW_REPLAN) == 0
        counts.task() == 3
        counts.lifetime() == 4
        counts.perRule() == [(REVIEW_REVISION): 2, (GATE_PLAN_INVALID): 1]
        counts.sinceHumanAct()*.number() == [1, 2, 3]
        counts == EARLIER
        counts.hashCode() == EARLIER.hashCode()
        counts.toString().startsWith('TransitionCounts[perRule={')
        counts.toString().contains('RuleRef[stage=review, signal=Signal[name=needs-revision]]=2')
        counts.toString().contains('}, task=3, lifetime=4, sinceHumanAct=[StageVisit[number=1, opening=SIGNALLED')
    }

    // Scenario: pipeline/stage-transitions / The report lists the transitions
    def "the counts keep each transition since the last human act with its rule, its source and its visit, oldest first"() {
        given: 'three transitions: a stage signal, an arbiter signal and another stage signal'
        def state = at(new Position.AtStage('review'), TransitionCounts.none())
        state = state.recordPassAndAdvance(AttemptRecords.signalling(passed(), NEEDS_REVISION), LAW.findStage('review'), LAW, ExecutorVersions.none())
        state = new TaskState(new Position.AtStage('review'), state.visit(), 0, [], UsageSnapshot.EMPTY,
        ExecutorVersions.none(), [], 0, state.transitions())
        state = applied(live(state).handle(new RunCommand.ArbiterDecided(decision(REPLAN), LAW)))
        state = new TaskState(new Position.AtStage('review'), state.visit(), 0, [], UsageSnapshot.EMPTY,
        ExecutorVersions.none(), [], 0, state.transitions())
        state = state.recordPassAndAdvance(AttemptRecords.signalling(passed(), NEEDS_REVISION), LAW.findStage('review'), LAW, ExecutorVersions.none())

        expect:
        state.transitions().sinceHumanAct() == [
            opened(5, REVIEW_REVISION, SignalSource.STAGE),
            opened(6, REVIEW_REPLAN, SignalSource.ARBITER),
            opened(7, REVIEW_REVISION, SignalSource.STAGE)
        ]
        state.transitions().sinceHumanAct().last() == state.visit()
    }

    def "a human act clears the transitions with the working counts, and a human's signal starts the list over"() {
        when:
        def state = applied(parked(at(new Position.AtStage('review'))).handle(Replies.returned(decision(NEEDS_REVISION), LAW)))

        then:
        state.transitions().sinceHumanAct() == [
            opened(5, REVIEW_REVISION, SignalSource.HUMAN)
        ]
        EARLIER.reset().sinceHumanAct().isEmpty()
    }

    def "recorded counts the transitions could not leave are refused: #why"() {
        when:
        TransitionCounts.recorded(visits, lifetime)

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains(message)

        where:
        why | visits | lifetime | message
        'a visit not opened by a signal' | [
            new StageVisit(2, VisitOpening.ADVANCED)
        ] | 1 | 'opens a signalled visit, not one opened ADVANCED'
        'a returned visit that keeps the reason of a signal' | [
            opened(2, REVIEW_REVISION).next(VisitOpening.RESUMED)
        ] | 1 | 'opens a signalled visit, not one opened RESUMED'
        'a visit repeated' | [
            opened(2, REVIEW_REVISION),
            opened(2, REVIEW_REVISION)
        ] | 2 | 'the recorded visit 2 does not follow the visit 2'
        'a visit before the one before it' | [
            opened(3, REVIEW_REVISION),
            opened(2, REVIEW_REVISION)
        ] | 2 | 'the recorded visit 2 does not follow the visit 3'
        'a lifetime below the task count' | [
            opened(1, REVIEW_REVISION),
            opened(2, REVIEW_REVISION)
        ] | 1 | 'the lifetime total 1 is below the task count 2'
    }

    def "recorded counts at their bounds are accepted"() {
        expect:
        TransitionCounts.recorded([opened(1, REVIEW_REVISION)], 1).lifetime() == 1
        TransitionCounts.recorded([
            opened(1, REVIEW_REVISION),
            opened(2, REVIEW_REVISION)
        ], 2).task() == 2
        TransitionCounts.recorded([], 9).lifetime() == 9
    }

    def "the recorded transitions are copied, and the transitions and the rule counts are unmodifiable"() {
        given:
        def source = [opened(1, REVIEW_REVISION)]
        def counts = TransitionCounts.recorded(source, 1)

        when:
        source << opened(2, REVIEW_REPLAN)

        then:
        counts.sinceHumanAct() == [opened(1, REVIEW_REVISION)]
        counts.perRule() == [(REVIEW_REVISION): 1]

        when:
        counts.perRule().put(REVIEW_REPLAN, 1)

        then:
        thrown(UnsupportedOperationException)

        when:
        counts.sinceHumanAct().add(opened(2, REVIEW_REPLAN))

        then:
        thrown(UnsupportedOperationException)
    }

    def "counts that differ in a transition or the lifetime total are not equal"() {
        expect:
        EARLIER != taken([(REVIEW_REVISION): 2, (GATE_PLAN_INVALID): 1], 5)
        EARLIER != taken([(REVIEW_REVISION): 2, (GATE_PLAN_INVALID): 1], 4, 2)
        EARLIER != taken([(REVIEW_REVISION): 3], 4)
        EARLIER != null
        EARLIER != 'counts'
        EARLIER.hashCode() != taken([(REVIEW_REVISION): 2, (GATE_PLAN_INVALID): 1], 5).hashCode()
        EARLIER.hashCode() != taken([(REVIEW_REVISION): 2, (GATE_PLAN_INVALID): 1], 4, 2).hashCode()
    }

    def "raising and resetting build fresh counts and leave the earlier ones as they were"() {
        when:
        def raised = EARLIER.raised(opened(5, REVIEW_REPLAN, SignalSource.ARBITER))
        def reset = EARLIER.reset()

        then:
        raised == TransitionCounts.recorded(EARLIER.sinceHumanAct() + [
            opened(5, REVIEW_REPLAN, SignalSource.ARBITER)
        ], 5)
        raised.perRule() == [(REVIEW_REVISION): 2, (GATE_PLAN_INVALID): 1, (REVIEW_REPLAN): 1]
        reset == TransitionCounts.recorded([], 4)
        EARLIER == taken([(REVIEW_REVISION): 2, (GATE_PLAN_INVALID): 1], 4)
    }

    def "a raise by a visit no signal opened is refused"() {
        when:
        EARLIER.raised(new StageVisit(5, VisitOpening.DECIDED))

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains('not one opened DECIDED')
    }
}
