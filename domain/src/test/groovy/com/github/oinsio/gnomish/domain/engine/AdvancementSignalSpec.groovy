package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.Replies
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
 * {@link Advancement} as the one chooser of a position for a stage, an event and a signal (design
 * D1, D6, D16 of add-signal-transitions): one feature per row 2 and 13 to 23 of that change's state
 * table. Each feature asks {@link Advancement} for its answer — a {@link PositionChoice.Chosen}
 * position, a {@link PositionChoice.Refused} naming the limit, or {@link PositionChoice.NoRule} —
 * and shows that the consumer of the row, the pass transition of {@link TaskState} or {@link
 * TaskRun#handle}, takes that answer.
 *
 * <p>What a refusal does to the task (the transition-stopped escalation, rows 14 and 18) is task
 * 3.3 and 6.2: here the consumers hold the position, the visit and the counts. The pending signal
 * of a gate is held by row 15 and followed by row 21's pending branch ({@code
 * TaskStatePendingSignalSpec}); a reply's line, mistyped or absent (rows 20, 21 and 23), is read from
 * its text in {@code DecisionBuilderSignalSpec} and {@code GateReplySpec}.
 *
 * <p>Implements FR2, FR6, FR7, FR8 of add-signal-transitions (task 3.2).
 */
class AdvancementSignalSpec extends Specification {

    static final AutonomyLimits LIMITS = new AutonomyLimits(3)
    static final TaskContext CONTEXT = new TaskContext('TASK-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), [])
    static final EscalationReport QUESTION = EscalationKindSpec.SAMPLES[EscalationReport.DecisionNeeded]

    static final Signal NEEDS_REVISION = new Signal('needs-revision')
    static final Signal REPLAN = new Signal('replan')
    static final Signal SIGN = new Signal('sign')
    static final Signal PLAN_INVALID = new Signal('plan-invalid')
    static final Signal AGAIN = new Signal('again')

    static final RuleRef REVIEW_REVISION = new RuleRef('review', NEEDS_REVISION)
    static final RuleRef REVIEW_REPLAN = new RuleRef('review', REPLAN)
    static final RuleRef REVIEW_SIGN = new RuleRef('review', SIGN)
    static final RuleRef GATE_PLAN_INVALID = new RuleRef('review-plan', PLAN_INVALID)
    static final RuleRef SIDE_AGAIN = new RuleRef('revise-plan', AGAIN)

    static StageDefinition stage(String name, AdvancementMode mode, List<TransitionRule> rules = [], StageExit exit = null) {
        new StageDefinition(name, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [], LIMITS, mode, false, null, rules, Optional.ofNullable(exit))
    }

    static TransitionRule rule(Signal signal, String target, Set<SignalSource> sources, Integer limit = null) {
        new TransitionRule(signal, target, sources, limit == null ? OptionalInt.empty() : OptionalInt.of(limit), sources.contains(SignalSource.ARBITER) ? Optional.of('choose ' + signal.name()) : Optional.empty())
    }

    /**
     * plan, review-plan (a gate), implement, review on the main line. review gives needs-revision to
     * implement (any source), replan to plan (the arbiter only, its own limit 2) and sign to the side
     * gate sign-off (the stage only); review-plan gives plan-invalid to the side stage revise-plan (a
     * human only). The side stage revise-plan exits to plan and gives again to plan (a human only);
     * the side gate sign-off exits to the end. The limits are the defaults, rule 5 and task 15.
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
            rule(REPLAN, 'plan', [SignalSource.ARBITER] as Set, 2),
            rule(SIGN, 'sign-off', [SignalSource.STAGE] as Set)
        ])
    ], null, [], [], [
        stage('revise-plan', AdvancementMode.AUTO, [
            rule(AGAIN, 'plan', [SignalSource.HUMAN] as Set)
        ], new StageExit.ToStage('plan')),
        stage('sign-off', AdvancementMode.MANUAL, [], new StageExit.End())
    ], TransitionLimits.DEFAULTS)

    /** {@link #LAW} with the gate's rule open to the stage too, so a passing round's signal can wait at the gate. */
    static final PipelineDefinition LAW_WITH_PENDING = new PipelineDefinition('1', LIMITS, LAW.stages().collect {
        it.name() == 'review-plan'
        ? stage('review-plan', AdvancementMode.MANUAL, [
            rule(PLAN_INVALID, 'revise-plan', [
                SignalSource.HUMAN,
                SignalSource.STAGE
            ] as Set)
        ])
        : it
    }, null, [], [], LAW.sideStages(), TransitionLimits.DEFAULTS)

    /** {@code count} transitions of {@code rule} since the last human act, {@code lifetime} in the task's life. */
    static TransitionCounts counts(RuleRef rule, int count, int lifetime = count) {
        TransitionCountsSpec.taken(count == 0 ? [:] : [(rule): count], lifetime)
    }

    /** Fifteen transitions over three rules since the last human act: the task limit is spent, no rule limit is. */
    static final TransitionCounts TASK_SPENT = TransitionCountsSpec.taken(
    [(REVIEW_REVISION): 4, (GATE_PLAN_INVALID): 4, (SIDE_AGAIN): 4, (new RuleRef('plan', AGAIN)): 3], 15)

    static TaskState at(Position position, TransitionCounts counts = TransitionCounts.none()) {
        new TaskState(position, new StageVisit(4, VisitOpening.ADVANCED), 1, [], UsageSnapshot.EMPTY,
        ExecutorVersions.none(), [], 1, counts)
    }

    static TaskRun live(TaskState state) {
        new TaskRun(CONTEXT, state, null, null, false)
    }

    static TaskRun parked(TaskState state) {
        new TaskRun(CONTEXT, state, new RecordedOutcome.Escalated(QUESTION), QUESTION, true)
    }

    static TaskRun gated(TaskState state) {
        new TaskRun(CONTEXT, state, new RecordedOutcome.Paused((state.position() as Position.AwaitingApproval).stage()), null, true)
    }

    static Decision decision(Signal signal) {
        new Decision('do it', null, 'alice', null, null, DecisionScope.TASK, null, Optional.ofNullable(signal))
    }

    static AttemptRecord passed() {
        AttemptRecords.of(0, AttemptRecord.Result.PASSED, Instant.EPOCH, [], ExecutorUsage.none(), [], Stop.none())
    }

    static AttemptRecord failed() {
        AttemptRecords.of(0, AttemptRecord.Result.QUALITY_FAILURE, Instant.EPOCH, [], ExecutorUsage.none(), [], Stop.none())
    }

    static TaskRun applied(RunChange change) {
        (change as RunChange.Applied).run()
    }

    // --- Row 2: at stage S --round passed, no signal, auto--> at S's exit ---

    // Scenario: pipeline/stage-transitions / A passing round with no signal takes the stage's exit
    def "row 2: a pass with no signal of #name leaves the task at its exit, #exit"() {
        given:
        def passing = LAW.findStage(name)

        expect: 'the exit is the next main-line stage, the end past the last one, or a side stage’s declared exit'
        Advancement.positionAfter(LAW, passing) == exit

        and: 'the pass transition takes it, in a visit opened advanced when it is a stage'
        def next = at(new Position.AtStage(name)).recordPassAndAdvance(passed(), passing, LAW, ExecutorVersions.none())
        next.position() == exit
        next.visit() == (exit instanceof Position.AtStage ? new StageVisit(5, VisitOpening.ADVANCED) : new StageVisit(4, VisitOpening.ADVANCED))
        next.transitions() == TransitionCounts.none()

        where:
        name | exit
        'plan' | new Position.AtStage('review-plan')
        'implement' | new Position.AtStage('review')
        'review' | new Position.PipelineEnd()
        'revise-plan' | new Position.AtStage('plan')
    }

    // --- Row 13: at stage S --round passed with a signal, auto, the rule holds--> at the rule's target ---

    // Scenario: pipeline/stage-transitions / A passing round with a signal goes to the rule's target
    def "row 13: a pass with a signal whose rule holds is chosen at the rule's target, and the pass transition takes it"() {
        given:
        def earlier = counts(REVIEW_REVISION, 4, 9)

        expect: 'the chosen position is the target, with the rule and the source stage'
        Advancement.positionOn(LAW, 'review', NEEDS_REVISION, SignalSource.STAGE, earlier, []) ==
        new PositionChoice.Chosen(new Position.AtStage('implement'), new EntryReason(REVIEW_REVISION, SignalSource.STAGE))
        Advancement.positionOn(LAW, 'review', SIGN, SignalSource.STAGE, earlier, []) ==
        new PositionChoice.Chosen(new Position.AtStage('sign-off'), new EntryReason(REVIEW_SIGN, SignalSource.STAGE))

        when:
        def next = at(new Position.AtStage('review'), earlier).recordPassAndAdvance(AttemptRecords.signalling(passed(), NEEDS_REVISION), LAW.findStage('review'), LAW, ExecutorVersions.none())

        then:
        next.position() == new Position.AtStage('implement')
        next.visit() == new StageVisit(5, VisitOpening.SIGNALLED, Optional.of(new EntryReason(REVIEW_REVISION, SignalSource.STAGE)))
        next.transitions() == counts(REVIEW_REVISION, 5, 10)
    }

    // --- Row 14: at stage S --round passed with a signal, auto, a limit stops it--> parked at S ---

    def "row 14: a pass with a signal whose #limit limit is spent is refused, naming the limit #value"() {
        expect:
        Advancement.positionOn(LAW, 'review', signal, source, spent, []) == new PositionChoice.Refused(rule, limit, value)

        where:
        signal | source | spent || rule | limit | value
        NEEDS_REVISION | SignalSource.STAGE | counts(REVIEW_REVISION, 5) || REVIEW_REVISION | PositionChoice.Limit.RULE | 5
        REPLAN | SignalSource.ARBITER | counts(REVIEW_REPLAN, 2) || REVIEW_REPLAN | PositionChoice.Limit.RULE | 2
        SIGN | SignalSource.STAGE | TASK_SPENT || REVIEW_SIGN | PositionChoice.Limit.TASK | 15
        NEEDS_REVISION | SignalSource.STAGE | TransitionCountsSpec.taken([(REVIEW_REVISION): 5, (SIDE_AGAIN): 10], 15) ||
        REVIEW_REVISION | PositionChoice.Limit.RULE | 5
    }

    def "row 14: one transition short of each limit is still chosen"() {
        expect:
        Advancement.positionOn(LAW, 'review', signal, source, below, []) instanceof PositionChoice.Chosen

        where:
        signal | source | below
        NEEDS_REVISION | SignalSource.STAGE | counts(REVIEW_REVISION, 4)
        REPLAN | SignalSource.ARBITER | counts(REVIEW_REPLAN, 1)
        SIGN | SignalSource.STAGE | TransitionCountsSpec.taken([(REVIEW_REVISION): 4, (SIDE_AGAIN): 4, (GATE_PLAN_INVALID): 4, (REVIEW_SIGN): 2], 14)
    }

    def "row 14: the pass transition takes the refusal: the round is recorded and the position, the visit and the counts are held"() {
        given:
        def spent = counts(REVIEW_REVISION, 5)
        def state = at(new Position.AtStage('review'), spent)

        when:
        def next = state.recordPassAndAdvance(AttemptRecords.signalling(passed(), NEEDS_REVISION), LAW.findStage('review'), LAW, ExecutorVersions.none())

        then:
        next == state.recordUnburnedRound(AttemptRecords.signalling(passed(), NEEDS_REVISION), ExecutorVersions.none())
                .refusing(new RefusedSignal(new EntryReason(REVIEW_REVISION, SignalSource.STAGE), []))
        next.position() == new Position.AtStage('review')
        next.visit() == new StageVisit(4, VisitOpening.ADVANCED)
        next.transitions() == spent
        next.attempts()*.result() == [AttemptRecord.Result.PASSED]
        next.attemptsUsed() == 1
    }

    // --- Row 15: at stage S --round passed with a signal, manual--> awaiting approval of S ---

    def "row 15: a pass of a manual stage stops at its gate, and the pass transition holds its signal there"() {
        given:
        def gate = LAW.findStage('review-plan')

        expect: 'the pass of a manual stage leaves the task at its gate'
        Advancement.positionAfter(LAW, gate) == new Position.AwaitingApproval('review-plan')

        when:
        def next = at(new Position.AtStage('review-plan'), counts(REVIEW_REVISION, 5)).recordPassAndAdvance(AttemptRecords.signalling(passed(), PLAN_INVALID), gate, LAW, ExecutorVersions.none())

        then: 'no limit is judged here: the approval, a human act, resets the counts first'
        next.position() == new Position.AwaitingApproval('review-plan')
        next.visit() == new StageVisit(4, VisitOpening.ADVANCED)
        next.transitions() == counts(REVIEW_REVISION, 5)
        next.pendingSignal() == Optional.of(new PendingSignal(PLAN_INVALID, SignalSource.STAGE, []))
        next.attemptsUsed() == 0
        next.consultsUsed() == 0
        next.attempts()*.visit() == [4]
        next.attempts()*.signal() == [Optional.of(PLAN_INVALID)]
    }

    // --- Row 16: at stage S --round failed verification--> as rows 5 and 6, the signal ignored ---

    def "row 16: a failed round asks no position: it burns an attempt at the stage and counts no transition"() {
        given:
        def state = at(new Position.AtStage('review'), counts(REVIEW_REVISION, 2))

        when:
        def next = state.recordQualityFailure(failed(), ExecutorVersions.none())

        then:
        next.position() == new Position.AtStage('review')
        next.visit() == state.visit()
        next.attemptsUsed() == 2
        next.transitions() == counts(REVIEW_REVISION, 2)
    }

    // --- Row 17: at stage S --round stopped, the arbiter chose a rule's option, the rule holds--> at the target ---

    def "row 17: an arbiter's signal whose rule holds is chosen, and the decision takes it with no reset"() {
        given:
        def earlier = counts(REVIEW_REVISION, 3)

        expect:
        Advancement.positionOn(LAW, 'review', REPLAN, SignalSource.ARBITER, earlier, []) ==
        new PositionChoice.Chosen(new Position.AtStage('plan'), new EntryReason(REVIEW_REPLAN, SignalSource.ARBITER))

        when:
        def run = applied(live(at(new Position.AtStage('review'), earlier)).handle(new RunCommand.ArbiterDecided(decision(REPLAN), LAW)))

        then:
        run.context() == CONTEXT.withDecision(decision(REPLAN))
        run.state().position() == new Position.AtStage('plan')
        run.state().visit() == new StageVisit(5, VisitOpening.SIGNALLED, Optional.of(new EntryReason(REVIEW_REPLAN, SignalSource.ARBITER)), OptionalInt.of(1))
        run.state().transitions() == TransitionCounts.recorded(earlier.sinceHumanAct() + [run.state().visit()], 4)
        run.state().transitions().perRule() == [(REVIEW_REVISION): 3, (REVIEW_REPLAN): 1]
    }

    // --- Row 18: at stage S --round stopped, the arbiter chose a rule's option, a limit stops it--> parked at S ---

    def "row 18: an arbiter's signal whose limit is spent is refused, and the decision is recorded with the refusal and the rest of the state held"() {
        given:
        def state = at(new Position.AtStage('review'), counts(REVIEW_REPLAN, 2))

        expect:
        Advancement.positionOn(LAW, 'review', REPLAN, SignalSource.ARBITER, state.transitions(), []) ==
        new PositionChoice.Refused(REVIEW_REPLAN, PositionChoice.Limit.RULE, 2)

        when:
        def run = applied(live(state).handle(new RunCommand.ArbiterDecided(decision(REPLAN), LAW)))

        then:
        run == new TaskRun(CONTEXT.withDecision(decision(REPLAN)), state.refusing(new RefusedSignal(new EntryReason(REVIEW_REPLAN, SignalSource.ARBITER), [])), null, null, false)
    }

    // --- Row 19: parked at S --a human replied with a signal, a rule allows human--> at the target ---

    // Scenario: pipeline/stage-transitions / A reply after a spent limit lets the rule fire again
    def "row 19: a human's signal is judged after the reset, so a spent rule fires again and counts one"() {
        given: 'a task parked on the spent limit of the rule'
        def spent = counts(REVIEW_REVISION, 5, 8)
        def state = at(new Position.AtStage('review'), spent)
        def refused = Advancement.positionOn(LAW, 'review', NEEDS_REVISION, SignalSource.STAGE, spent, []) as PositionChoice.Refused
        def stopped = TransitionStoppedReport.of(refused, state)
        def onTheLimit = new TaskRun(CONTEXT, state, new RecordedOutcome.Escalated(stopped), stopped, false)

        expect: 'refused against the spent counts, chosen against the reset ones'
        Advancement.positionOn(LAW, 'review', NEEDS_REVISION, SignalSource.HUMAN, spent, []) instanceof PositionChoice.Refused
        Advancement.positionOn(LAW, 'review', NEEDS_REVISION, SignalSource.HUMAN, counts(REVIEW_REVISION, 0, 8), []) ==
        new PositionChoice.Chosen(new Position.AtStage('implement'), new EntryReason(REVIEW_REVISION, SignalSource.HUMAN))

        when:
        def run = applied(onTheLimit.handle(Replies.returned(decision(NEEDS_REVISION), LAW)))

        then:
        run.outcome() == null
        run.state().position() == new Position.AtStage('implement')
        run.state().visit() == new StageVisit(5, VisitOpening.SIGNALLED, Optional.of(new EntryReason(REVIEW_REVISION, SignalSource.HUMAN)), OptionalInt.of(1))
        run.state().transitions() == TransitionCounts.recorded([run.state().visit()], 9)
    }

    // --- Row 20: parked at S --a human replied with a signal the law does not follow--> as row 9 ---

    def "row 20: a reply whose signal has no rule for a human is no position: #why, so the reply is an ordinary decision"() {
        given:
        def state = at(new Position.AtStage(stage), counts(REVIEW_REVISION, 2))

        expect:
        Advancement.positionOn(LAW, stage, signal, SignalSource.HUMAN, state.transitions(), []) == new PositionChoice.NoRule()

        when:
        def run = applied(parked(state).handle(Replies.returned(decision(signal), LAW)))

        then:
        run.state() == state.humanDecided()
        run.state().position() == new Position.AtStage(stage)

        where:
        why | stage | signal
        'the rule allows only the arbiter' | 'review' | REPLAN
        'the rule allows only the stage' | 'review' | SIGN
        'the stage declares no rule for it' | 'review' | AGAIN
        'the stage declares no rule at all' | 'plan' | NEEDS_REVISION
        'the stage is not declared' | 'gone' | NEEDS_REVISION
    }

    // --- Row 21: awaiting approval of S --approval, no pending signal--> S's exit ---

    // Scenario: pipeline/stage-transitions / Approval with no pending signal takes the exit
    def "row 21: an approval of #gate takes the gate's exit, #exit, a side gate's declared one included"() {
        given:
        def position = new Position.AwaitingApproval(gate)

        expect:
        Advancement.afterApproval(LAW, gate, Optional.empty()) == new ApprovalTarget.Leads(exit)

        when:
        def run = applied(gated(at(position, counts(REVIEW_REVISION, 3))).handle(new RunCommand.Approve(position, LAW)))

        then:
        run.state().position() == exit
        run.state().visit() == new StageVisit(5, VisitOpening.APPROVED)
        run.state().transitions() == counts(REVIEW_REVISION, 0, 3)

        where:
        gate | exit
        'review-plan' | new Position.AtStage('implement')
        'sign-off' | new Position.PipelineEnd()
    }

    // --- Row 22: awaiting approval of S --a reply with a signal, a rule allows human--> at the target ---

    def "row 22: a reply at a gate with a signal is chosen after the reset and moves the task to the rule's target"() {
        given:
        def position = new Position.AwaitingApproval('review-plan')
        def spent = TASK_SPENT

        expect:
        Advancement.positionOn(LAW, 'review-plan', PLAN_INVALID, SignalSource.HUMAN, spent, []) instanceof PositionChoice.Refused

        when:
        def run = applied(gated(at(position, spent)).handle(Replies.returned(decision(PLAN_INVALID), LAW)))

        then:
        run.context() == CONTEXT.withDecision(decision(PLAN_INVALID))
        run.outcome() == null
        run.state().position() == new Position.AtStage('revise-plan')
        run.state().visit() == new StageVisit(5, VisitOpening.SIGNALLED, Optional.of(new EntryReason(GATE_PLAN_INVALID, SignalSource.HUMAN)), OptionalInt.of(1))
        run.state().transitions() == TransitionCounts.recorded([run.state().visit()], 16)
    }

    // --- Row 23: awaiting approval of S --a reply with no signal the gate can follow--> awaiting approval of S ---

    def "row 23: a reply at a gate with a signal the law gives no human there is no position, and nothing is written"() {
        given:
        def run = gated(at(new Position.AwaitingApproval('review-plan')))

        expect:
        Advancement.positionOn(LAW, 'review-plan', signal, SignalSource.HUMAN, TransitionCounts.none(), []) == new PositionChoice.NoRule()
        run.handle(Replies.returned(decision(null), new UnhonouredLine.OfSignal(SignalLine.spell(signal)), LAW)) == new RunChange.Refused(RunRefusal.REPLY_AT_GATE)

        where:
        signal << [NEEDS_REVISION, AGAIN]
    }

    // --- The refusal of a human's signal, which the reset makes unreachable through the counts alone ---

    def "a refused human signal records the decision with the refusal and holds the rest of the run: #place"() {
        given: 'a task limit of zero, which the load checks refuse, is the only way to spend a limit the reset leaves'
        def tight = new PipelineDefinition('1', LIMITS, LAW.stages(), null, [], [], LAW.sideStages(), new TransitionLimits(5, 0))
        def before = factory(at(position))

        when:
        def run = applied(before.handle(Replies.returned(decision(signal), tight)))

        then:
        run == new TaskRun(CONTEXT.withDecision(decision(signal)), before.state().refusing(new RefusedSignal(new EntryReason(rule, SignalSource.HUMAN), [])), before.outcome(), before.lastEscalation(), before.trackerWriteOwed())

        where:
        place | position | signal | rule | factory
        'parked' | new Position.AtStage('review') | NEEDS_REVISION | REVIEW_REVISION | { TaskState s ->
            parked(s)
        }
        'at a gate' | new Position.AwaitingApproval('review-plan') | PLAN_INVALID | GATE_PLAN_INVALID | { TaskState s ->
            gated(s)
        }
    }

    def "an arbiter's decision at the pipeline end takes no rule"() {
        given:
        def state = at(new Position.PipelineEnd())

        expect:
        applied(live(state).handle(new RunCommand.ArbiterDecided(decision(NEEDS_REVISION), LAW))).state() == state.decided()
    }
}
