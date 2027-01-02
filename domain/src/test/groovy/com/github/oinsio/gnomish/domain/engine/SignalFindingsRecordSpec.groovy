package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.SignalFindings
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant

/**
 * The findings a round gives with its signal, from the engine's round to the record and the next
 * request (FR12, FR13; design D7, D12, D13 of add-signal-transitions): the visit the signal opens
 * carries them, a gate holds them with the signal until it is opened, and they stay as long as the task
 * stands at the stage they sent it to.
 */
class SignalFindingsRecordSpec extends SignalledPassSpecBase {

    private static final List<VerdictAnswer.Result> FINDINGS = SignalFindings.TWO
    private static final RuleRef RULE = new RuleRef('review', NEEDS_REVISION)
    private static final EntryReason REASON = new EntryReason(RULE, SignalSource.STAGE)

    /** {@code review} stops at its gate; its signal may come from the round or from a human. */
    private static final PipelineDefinition GATED = law([
        stage('implement'),
        gate(),
        stage('deliver')
    ])

    private static StageDefinition gate() {
        def plain = stage('review', [:], AdvancementMode.MANUAL)
        new StageDefinition('review', 'purpose', [], [], plain.executor(), 'instructions.md',
        plain.verify(), LIMITS, AdvancementMode.MANUAL, false, null, [
            new TransitionRule(NEEDS_REVISION, 'implement', [
                SignalSource.STAGE,
                SignalSource.HUMAN
            ] as Set, OptionalInt.empty(), Optional.empty())
        ], Optional.empty())
    }

    /** The next round passes its checks and gives {@code needs-revision} with {@code findings}. */
    private void signals(List<VerdictAnswer.Result> findings, Verdict verdict = new Verdict.Pass(null, [])) {
        executor.scripted << new ExecutionResult(new ExecutionResult.Completed(),
                new ExecutionResult.SignalReply(UntrustedText.subprocess('needs-revision'), findings),
                ExecutorUsage.none(), new ToolTrace(new AttemptKey('TASK-1', 'any', 0), []), [])
        checks.scripted << verdict
    }

    def "FR12, row 13: the round's one commit opens the visit with the findings, and every round of the visit is told of them"() {
        given: 'review signals, and the first round of implement fails its check'
        passes([null] as String[])
        signals(FINDINGS)
        passes(null, null, null)
        checks.scripted[2] = new Verdict.Fail([
            new Finding('red', null, null)
        ])

        when:
        def outcome = run(LAW)

        then: 'the commit that records the signal carries them, and no commit of its own was added'
        outcome instanceof TaskOutcome.Completed
        persistence.entries.size() == 5
        def committed = persistence.entries[1].state
        committed.visit().findings() == FINDINGS
        committed.visit().reason() == Optional.of(REASON)
        committed.transitions().sinceHumanAct() == [committed.visit()]

        and: 'both rounds of the visit get them, and no round of another visit does'
        executor.requests*.entryExplanation() == [
            new EntryExplanation.NoReason(),
            new EntryExplanation.NoReason(),
            new EntryExplanation.BySignal(REASON, new EntryDecision.NotGiven(), FINDINGS),
            new EntryExplanation.BySignal(REASON, new EntryDecision.NotGiven(), FINDINGS),
            new EntryExplanation.NoReason()
        ]
        outcome.finalState().visit().findings() == []
    }

    def "FR5, row 16: the findings of a signal whose round fails its checks are not recorded with a visit"() {
        given:
        signals(FINDINGS, new Verdict.Fail([
            new Finding('red', null, null)
        ]))
        passes([null] as String[])

        when:
        run(LAW, StartStates.at('review'))

        then:
        persistence.entries*.state*.visit()*.findings() == [[], []]
    }

    def "FR11, row 15: the gate's commit holds the findings with the signal, and #how opens the visit with them"() {
        given:
        signals(FINDINGS)

        when:
        def paused = run(GATED, StartStates.at('review')) as TaskOutcome.Paused

        then:
        persistence.entries*.state == [paused.finalState()]
        paused.finalState().pendingSignal() == Optional.of(new PendingSignal(NEEDS_REVISION, SignalSource.STAGE, FINDINGS))
        paused.finalState().visit().findings() == []

        when:
        def opened = (parkedRun(paused.finalState()).handle(command) as RunChange.Applied).run().state()

        then:
        opened.position() == new Position.AtStage('implement')
        opened.visit().openedBySignal() == Optional.of(REASON)
        opened.visit().findings() == FINDINGS
        opened.pendingSignal().isEmpty()

        where:
        how | command
        'a bare approval' | new RunCommand.Approve(new Position.AwaitingApproval('review'), GATED)
        'a reply with no signal of its own' | replied('go on')
    }

    // Row 22: the human's signal wins, and the findings belong to the signal it replaced
    def "FR11, row 22: a human's own signal at the gate opens a visit with none of the pending findings"() {
        given:
        signals(FINDINGS)
        def paused = run(GATED, StartStates.at('review')) as TaskOutcome.Paused

        when:
        def opened = (parkedRun(paused.finalState()).handle(replied('Signal: needs-revision\nagain')) as RunChange.Applied).run().state()

        then:
        opened.visit().openedBySignal() == Optional.of(new EntryReason(RULE, SignalSource.HUMAN))
        opened.visit().findings() == []
    }

    def "D13: a visit opened #opening #what the findings of the visit before it"() {
        expect:
        StageVisit.first().signalled(REASON, FINDINGS).next(opening).findings() == (kept ? FINDINGS : [])

        where:
        opening | kept
        VisitOpening.RESUMED | true
        VisitOpening.DECIDED | true
        VisitOpening.STARTED | false
        VisitOpening.ADVANCED | false
        VisitOpening.APPROVED | false
        what = kept ? 'keeps' : 'drops'
    }

    def "D13: findings on a visit #what are refused"() {
        when:
        new StageVisit(5, opening, Optional.ofNullable(reason), decision, FINDINGS)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'StageVisit.findings must be empty on a visit no round\'s signal explains'

        where:
        what | opening | reason | decision
        'an arbiter\'s signal opened' | VisitOpening.SIGNALLED | new EntryReason(RULE, SignalSource.ARBITER) | OptionalInt.of(1)
        'a human\'s signal opened' | VisitOpening.SIGNALLED | new EntryReason(RULE, SignalSource.HUMAN) | OptionalInt.of(1)
        'that keeps a human\'s reason' | VisitOpening.RESUMED | new EntryReason(RULE, SignalSource.HUMAN) | OptionalInt.of(1)
        'with no reason' | VisitOpening.ADVANCED | null | OptionalInt.empty()
    }

    def "the record holds a copy nobody can change"() {
        given:
        def mutable = new ArrayList<>(FINDINGS)
        def visit = StageVisit.first().signalled(REASON, mutable)
        def pending = new PendingSignal(NEEDS_REVISION, SignalSource.STAGE, mutable)
        def told = new EntryExplanation.BySignal(REASON, new EntryDecision.NotGiven(), mutable)

        when:
        mutable.clear()

        then:
        [
            visit.findings(),
            pending.findings(),
            told.findings()
        ] == [FINDINGS] * 3
    }

    private static TaskRun parkedRun(TaskState gated) {
        new TaskRun(CONTEXT, gated, new RecordedOutcome.Paused('review'), null, true)
    }

    private static RunCommand replied(String text) {
        new RunCommand.ReturnWithReply(DecisionBuilder.answering(GATED, new Position.AwaitingApproval('review'), null, [], text,
        HumanAuthor.TRACKER, Instant.EPOCH), GATED)
    }
}
