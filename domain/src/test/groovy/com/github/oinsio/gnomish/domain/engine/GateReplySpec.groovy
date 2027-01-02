package com.github.oinsio.gnomish.domain.engine

import static com.github.oinsio.gnomish.domain.engine.AdvancementSignalSpec.GATE_PLAN_INVALID
import static com.github.oinsio.gnomish.domain.engine.AdvancementSignalSpec.PLAN_INVALID

import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * A human's reply at a gate, from its text to the run it leaves (rows 21, 22 and 23 of
 * add-signal-transitions' state table; design D9, D12): the one decision builder reads the reply,
 * and {@link TaskRun#handle} decides from its whole answer whether the gate is approved. No feature
 * states the decision as data, because the difference between rows 21 and 23 is only in what the
 * builder says about the reply's first line.
 *
 * <p>Implements FR10, FR11 of add-signal-transitions (task 7.5).
 */
class GateReplySpec extends Specification {

    private static final PipelineDefinition LAW = AdvancementSignalSpec.LAW_WITH_PENDING
    private static final Instant AT = Instant.parse('2026-12-28T10:00:00Z')
    private static final Position GATE = new Position.AwaitingApproval('review-plan')
    private static final Decision EARLIER = new Decision('use MySQL', 'plan', 'tracker', AT, DecisionScope.TASK)
    private static final TaskContext CONTEXT =
    new TaskContext('TASK-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), [EARLIER])
    private static final PendingSignal PENDING = new PendingSignal(PLAN_INVALID, SignalSource.STAGE, [])
    private static final TransitionCounts SPENT = TransitionCounts.recorded([
        new StageVisit(2, VisitOpening.SIGNALLED, Optional.of(new EntryReason(GATE_PLAN_INVALID, SignalSource.STAGE)))
    ], 9)

    private static TaskRun gated(Optional<PendingSignal> pending = Optional.empty(), RecordedOutcome outcome = new RecordedOutcome.Paused('review-plan')) {
        def round = AttemptRecords.of(0, AttemptRecord.Result.PASSED, AT, [], ExecutorUsage.none(), [], Stop.none()).inVisit(4)
        def state = new TaskState(GATE, new StageVisit(4, VisitOpening.ADVANCED), 0, [round], UsageSnapshot.EMPTY,
        ExecutorVersions.none(), [], 0, SPENT, pending, Optional.empty())
        new TaskRun(CONTEXT, state, outcome, null, true)
    }

    private static DecisionBuilder.Answer answer(String reply) {
        DecisionBuilder.answering(LAW, GATE, null, CONTEXT.decisions(), reply, HumanAuthor.TRACKER, AT)
    }

    private static RunChange returned(TaskRun run, String reply) {
        run.handle(new RunCommand.ReturnWithReply(answer(reply), LAW))
    }

    // Scenario: pipeline/stage-transitions / A reply at a gate without a signal line is recorded and approves
    // Scenario: pipeline/stage-engine / A reply at a gate approves it as a decision
    def "row 21: a reply with no signal line is recorded as a decision and approves the gate: #what"() {
        when:
        def run = (returned(gated(pending), 'Looks good, go on.') as RunChange.Applied).run()

        then: 'the decision is recorded, the gate is consumed'
        run.context() == CONTEXT.withDecision(answer('Looks good, go on.').decision())
        run.outcome() == null
        !run.trackerWriteOwed()

        and: 'the state is the one a bare approval gives, the counts reset by the human act'
        run.state() == gated(pending).state().approved(LAW)
        run.state().position() == new Position.AtStage(stage)
        run.state().visit() == visit
        run.state().transitions().task() == counted
        run.state().pendingSignal().isEmpty()

        where:
        what | pending || stage | visit | counted
        'to the stage exit' | Optional.empty() || 'implement' | new StageVisit(5, VisitOpening.APPROVED) | 0
        'to the pending rule' | Optional.of(PENDING) || 'revise-plan' | new StageVisit(5, VisitOpening.SIGNALLED, Optional.of(new EntryReason(GATE_PLAN_INVALID, SignalSource.STAGE))) | 1
    }

    // Scenario: pipeline/stage-transitions / A reply at a gate with a signal line routes the task
    def "row 22: a signal a human may give moves the task to its rule's target, and a pending signal does not follow it: #what"() {
        when:
        def run = (returned(gated(pending), 'Signal: plan-invalid\nThe plan misses the index.') as RunChange.Applied).run()

        then:
        run.context().decisions().last().signal() == Optional.of(PLAN_INVALID)
        run.state().position() == new Position.AtStage('revise-plan')
        run.state().visit() == new StageVisit(5, VisitOpening.SIGNALLED, Optional.of(new EntryReason(GATE_PLAN_INVALID, SignalSource.HUMAN)), OptionalInt.of(2))
        run.state().transitions().task() == 1
        run.state().pendingSignal().isEmpty()

        where:
        what | pending
        'nothing pending' | Optional.empty()
        'a pending signal' | Optional.of(PENDING)
    }

    // Scenario: pipeline/stage-transitions / A mistyped signal at a gate approves nothing
    // Scenario: pipeline/stage-engine / A reply at a gate is refused
    def "row 23: a reply that begins with the word signal and gives no signal is refused: #line, #what"() {
        expect:
        returned(run, line + '\nThe plan misses the index.') == new RunChange.Refused(RunRefusal.REPLY_AT_GATE)

        where:
        [line, what, run] << [
            [
                'Signal:plan-invalid',
                'signal: plan-invalid',
                'Signal: needs-revision'
            ],
            [
                ['paused', gated()],
                [
                    'a signal pending',
                    gated(Optional.of(PENDING))
                ],
                [
                    'no outcome recorded',
                    gated(Optional.empty(), null)
                ],
                [
                    'an escalation recorded',
                    gated(Optional.empty(), new RecordedOutcome.Escalated(EscalationKindSpec.SAMPLES[EscalationReport.PipelineMismatch]))
                ]
            ]
        ].combinations().collect { l, r -> [l, r[0], r[1]] }
    }

    // Scenario: pipeline/stage-transitions / A reply at a gate may overrule a decision
    def "a reply at a gate that opens with '#line' is recorded and approves, superseding #supersedes"() {
        when:
        def run = (returned(gated(), line + '\nuse PostgreSQL') as RunChange.Applied).run()

        then:
        run.context().decisions().last().supersedes() == supersedes
        run.state().position() == new Position.AtStage('implement')

        and: 'a mistyped number is handed back to be reported, and refuses nothing'
        answer(line).unhonoured() == unhonoured

        where:
        line || supersedes | unhonoured
        'Supersedes: #1' || 1 | Optional.empty()
        'Supersedes: #7' || null | Optional.of(new UnhonouredLine.OfSupersede('Supersedes: #7'))
    }

    def "a signal the law gives a human nowhere at this gate is refused also when the decision is stated to carry it"() {
        given: 'a decision built against another law than the one the command carries'
        def foreign = new DecisionBuilder.Answer(new Decision('Signal: gone', 'review-plan', 'tracker', AT, null, DecisionScope.TASK, null, Optional.of(new Signal('gone'))), Optional.empty())

        expect:
        gated().handle(new RunCommand.ReturnWithReply(foreign, LAW)) == new RunChange.Refused(RunRefusal.REPLY_AT_GATE)
    }
}
