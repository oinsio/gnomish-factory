package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.TransitionLimits
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant

/**
 * A pickup of a task whose recorded signal has no rule in the law any more (FR15 of
 * add-signal-transitions; design D12 and the last pair of "Checks of the rule"): the run ends as a
 * pipeline mismatch naming the stage and the signal, before any port is called. Three records hold
 * such a signal: the pending signal of a gate, the reason of the visit a signal opened, and the
 * refusal the commit of a passed round recorded.
 */
class GoneRulePreflightSpec extends SignalledPassSpecBase {

    static final RuleRef REVISION = new RuleRef('review', NEEDS_REVISION)

    /** The law that lost the rule. */
    static final PipelineDefinition GONE = law([
        stage('implement'),
        stage('review')
    ])

    /** The law whose rule only an arbiter may use now. */
    static final PipelineDefinition ARBITER_ONLY = ruled('implement', SignalSource.ARBITER)

    static PipelineDefinition ruled(String target, SignalSource source) {
        def review = stage('review')
        law([
            stage('implement'),
            stage('test'),
            new StageDefinition(review.name(), review.purpose(), [], [], review.executor(), review.instructionsRef(), review.verify(),
            LIMITS, review.advancement(), false, null, [
                new TransitionRule(NEEDS_REVISION, target, [source] as Set, OptionalInt.empty(), Optional.empty())
            ], Optional.empty())
        ])
    }

    // Scenario: pipeline/stage-transitions / A rule that no longer allows the source counts as gone
    def "FR15: a gate whose pending signal has no rule is a mismatch naming the stage and the signal when #why"() {
        given:
        def gated = gate(Optional.of(new PendingSignal(NEEDS_REVISION, SignalSource.STAGE, [])))

        when: 'two pickups in turn, each of which loses its park'
        def first = run(definition, gated)
        def second = run(definition, first.finalState())

        then:
        first == new TaskOutcome.Escalated(gated, CONTEXT, new EscalationReport.PipelineMismatch(new MismatchCause.RuleGone(REVISION)))
        second == first
        nothingRan()

        where:
        why | definition
        'the stage declares none' | GONE
        'the rule no longer allows the source' | ARBITER_ONLY
        'the stage left the law with its rules' | law([stage('implement')])
    }

    // The approval and `take` ask the same judge before they write anything at a gate
    def "FR15: a gate with no pending signal whose stage left the law is a mismatch naming the stage"() {
        given:
        def gated = gate(Optional.empty())
        def staged = law([stage('implement')])
        def mismatch = new EscalationReport.PipelineMismatch(new MismatchCause.StaleStage(UntrustedText.branchDocument('review')))

        expect:
        RecordedRuleCheck.missing(staged, gated) == Optional.of(mismatch)
        run(staged, gated) == new TaskOutcome.Escalated(gated, CONTEXT, mismatch)
        nothingRan()
    }

    def "FR15: a gate whose pending signal still has its rule pauses again"() {
        given:
        def gated = gate(Optional.of(new PendingSignal(NEEDS_REVISION, SignalSource.STAGE, [])))

        expect:
        run(LAW, gated) == new TaskOutcome.Paused(gated, CONTEXT, 'review')
    }

    // Scenario: pipeline/stage-transitions / A visit opened by a signal whose rule is gone parks at the stage
    def "FR15: a visit a signal opened is a mismatch naming the rule's stage and the signal when #why, with #rounds"() {
        given:
        def entered = history.call(entered())

        when:
        def first = run(definition, entered)
        def second = run(definition, first.finalState())

        then:
        first == new TaskOutcome.Escalated(Engine.resumedFrom(entered), CONTEXT, new EscalationReport.PipelineMismatch(new MismatchCause.RuleGone(REVISION)))
        second == first
        nothingRan()

        where:
        why | definition | rounds | history
        'the stage declares none' | GONE | 'no round of its own' | { TaskState it ->
            it
        }
        'the rule no longer allows the source' | ARBITER_ONLY | 'no round of its own' | { TaskState it ->
            it
        }
        'the stage of the rule left the law' | law([stage('implement')]) | 'no round of its own' | { TaskState it ->
            it
        }
        'the stage declares none' | GONE | 'its attempts spent' | { TaskState it ->
            (0..<3).inject(it) { state, n ->
                state.recordQualityFailure(round(AttemptRecord.Result.QUALITY_FAILURE), ExecutorVersions.none())
            }
        }
    }

    def "FR15: a visit whose rule leads elsewhere now continues where the recorded transition took it"() {
        given:
        passes(null, null, null)

        when:
        def outcome = run(ruled('test', SignalSource.STAGE), entered())

        then:
        outcome instanceof TaskOutcome.Completed
        stagesRun().first() == 'implement'
    }

    def "FR15: the passed round of a refused transition is a mismatch once its rule is gone, and its stage does not run again"() {
        given: 'a round of review that passed with a signal a spent limit refused, its park lost'
        def once = law([
            stage('implement'),
            stage('review', ['needs-revision': 'review'])
        ], [], new TransitionLimits(1, 15))
        passes('needs-revision', 'needs-revision')
        assert run(once, StartStates.at('review')).report() instanceof EscalationReport.TransitionStopped
        def refused = decidedSince(persistence.entries.last().state)
        forget()

        when:
        def first = run(GONE, refused)
        def second = run(GONE, first.finalState())

        then:
        first.report() == new EscalationReport.PipelineMismatch(new MismatchCause.RuleGone(REVISION))
        second == first
        nothingRan()
    }

    // The way out of the park for a visit: the return is the human's confirmation, and the visit it
    // opens is no signal's, though it keeps the entry reason (D13), so the same law stops the task once and not for ever.
    def "FR15: a bare return of the mismatch opens a visit of its own, and the stage runs under the same law"() {
        given:
        def report = run(GONE, entered()).report()
        def parked = new TaskRun(CONTEXT, entered(), new RecordedOutcome.Escalated(report), report, false)
        passes(null, null)

        when:
        def returned = (parked.handle(new RunCommand.ReturnWithoutReply()) as RunChange.Applied).run().state()
        def outcome = run(GONE, returned)

        then:
        returned.visit() == new StageVisit(5, VisitOpening.RESUMED, Optional.of(new EntryReason(REVISION, SignalSource.STAGE)))
        outcome instanceof TaskOutcome.Completed
        stagesRun() == ['implement', 'review']
    }

    def "FR15: a visit a decision opened keeps the reason whose rule is gone, and its stage runs"() {
        given:
        passes(null, null)

        when:
        def outcome = run(GONE, entered().decided())

        then:
        entered().decided().visit().reason().get().rule() == REVISION
        outcome instanceof TaskOutcome.Completed
        stagesRun() == ['implement', 'review']
    }

    def "FR15: a recorded signal is no mismatch #where_"() {
        expect:
        run(GONE, state).class == outcome

        where:
        where_ | state || outcome
        'past the pipeline\'s end, where no transition is left' | at(new Position.PipelineEnd(), Optional.empty()) || TaskOutcome.Completed
        'at a gate that holds none: the visit\'s stage has passed' | gate(Optional.empty()) || TaskOutcome.Paused
    }

    /** The state at {@code implement} the signal of {@code review} opened, no round of the visit run. */
    private static TaskState entered() {
        at(new Position.AtStage('implement'), Optional.empty())
    }

    private static TaskState gate(Optional<PendingSignal> pending) {
        at(new Position.AwaitingApproval('review'), pending)
    }

    private static TaskState at(Position position, Optional<PendingSignal> pending) {
        def visit = new StageVisit(4, VisitOpening.SIGNALLED, Optional.of(new EntryReason(REVISION, SignalSource.STAGE)))
        new TaskState(position, visit, 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0,
        TransitionCounts.recorded([visit], 1), pending, Optional.empty())
    }

    /** {@code state} in a visit no signal opened: only the recorded refusal names the signal. */
    private static TaskState decidedSince(TaskState state) {
        new TaskState(state.position(), new StageVisit(state.visit().number(), VisitOpening.DECIDED), state.attemptsUsed(),
                state.attempts(), state.totals(), state.executorVersions(), [], 0, state.transitions(), Optional.empty(), state.refusedTransition())
    }

    private static AttemptRecord round(AttemptRecord.Result result) {
        AttemptRecords.of(0, result, Instant.EPOCH, [], ExecutorUsage.none(), [], Stop.none())
    }

    private void forget() {
        persistence.entries.clear()
        executor.requests.clear()
        listener.events.clear()
    }

    private void nothingRan() {
        assert executor.requests.isEmpty()
        assert persistence.entries.isEmpty()
        assert listener.events*.class.toSet() == [
            EngineEvent.RunStarted,
            EngineEvent.TaskFinished
        ].toSet()
    }
}
