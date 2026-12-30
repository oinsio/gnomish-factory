package com.github.oinsio.gnomish.domain.engine

import static com.github.oinsio.gnomish.domain.engine.AdvancementSignalSpec.*

import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.Replies
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * Which decision gave the signal that sent the task to its stage (design D13 as amended, D16 of
 * add-signal-transitions): {@link TaskRun#handle} opens the visit with the number of the decision it
 * appends, and that number stays with the entry reason for as long as the task stands at the stage.
 *
 * <p>Implements FR12 of add-signal-transitions (task 7.6b).
 */
class VisitDecisionSpec extends Specification {

    static final RuleRef BACK = new RuleRef('build', NEEDS_REVISION)

    /** One stage with a rule that leads back to it, open to every source and taken once between human acts. */
    static final PipelineDefinition LOOP = new PipelineDefinition('1', LIMITS, [
        stage('build', AdvancementMode.AUTO, [
            rule(NEEDS_REVISION, 'build', SignalSource.values() as Set, 1)
        ])
    ])

    static Decision saying(String body, Signal signal = null) {
        new Decision(body, null, 'alice', null, null, DecisionScope.TASK, null, Optional.ofNullable(signal))
    }

    /** {@code run} with {@code count} earlier decisions, the last of which gave the signal the row gives again. */
    static TaskRun after(int count, TaskRun run) {
        def context = (0..<count).inject(run.context()) { TaskContext so, int i ->
            so.withDecision(saying("earlier ${i + 1}", NEEDS_REVISION))
        }
        new TaskRun(context, run.state(), run.outcome(), run.lastEscalation(), run.trackerWriteOwed())
    }

    static TaskRun applied(RunChange change) {
        assert change instanceof RunChange.Applied
        change.run()
    }

    static TaskRun escalated(TaskRun run) {
        def report = new EscalationReport.AttemptsExhausted(1)
        applied(run.handle(new RunCommand.End(new RecordedOutcome.Escalated(report), TrackerWrite.NONE)))
    }

    def "#row with #earlier earlier decisions opens the visit with the number of the decision it records"() {
        given:
        def before = after(earlier, start)

        when:
        def run = applied(before.handle(command))

        then: 'the number is the decision\'s place in the list, counted from one, as Supersedes counts'
        run.state().visit().opening() == VisitOpening.SIGNALLED
        run.state().visit().decision() == OptionalInt.of(earlier + 1)
        run.context().decisions()[run.state().visit().decision().asInt - 1].is(given)

        and: 'the transition the counts keep names the same decision'
        run.state().transitions().sinceHumanAct().last() == run.state().visit()

        where:
        [
            row,
            start,
            given,
            command,
            earlier
        ] << [
            [
                [
                    'row 17, an arbiter\'s decision',
                    live(at(new Position.AtStage('review'))),
                    saying('by the arbiter', REPLAN)
                ].with {
                    it + [
                        new RunCommand.ArbiterDecided(it[2], LAW)
                    ]
                },
                [
                    'row 19, a reply on a park',
                    parked(at(new Position.AtStage('review'))),
                    saying('by a human', NEEDS_REVISION)
                ].with { it + [Replies.returned(it[2], LAW)] },
                [
                    'row 22, a reply at a gate',
                    gated(at(new Position.AwaitingApproval('review-plan'))),
                    saying('at the gate', PLAN_INVALID)
                ].with { it + [Replies.returned(it[2], LAW)] },
            ],
            [0, 2]
        ].combinations().collect { it[0] + [it[1]] }
    }

    // The visit's own signal is refused the second time; a human's plain reply then opens the next visit
    def "a later decision whose signal is refused leaves the number of the decision that was followed"() {
        given: 'the first decision is followed'
        def first = applied(live(at(new Position.AtStage('build')))
                .handle(new RunCommand.ArbiterDecided(saying('rationale A', NEEDS_REVISION), LOOP)))

        when: 'the second gives the same signal, and the spent limit refuses it'
        def refused = applied(first.handle(new RunCommand.ArbiterDecided(saying('rationale B', NEEDS_REVISION), LOOP)))

        then:
        refused.state().refusedTransition().present
        refused.context().decisions()*.body() == ['rationale A', 'rationale B']
        refused.state().visit() == first.state().visit()
        refused.state().visit().decision() == OptionalInt.of(1)

        when: 'a human replies with no signal, then returns the task once more with no reply'
        def replied = applied(escalated(refused).handle(Replies.returned(saying('go on'), LOOP)))
        def resumed = applied(escalated(replied).handle(new RunCommand.ReturnWithoutReply()))

        then: 'both visits keep the reason and the number of the first decision'
        [replied, resumed]*.state()*.visit()*.opening() == [
            VisitOpening.DECIDED,
            VisitOpening.RESUMED
        ]
        [replied, resumed]*.state()*.visit()*.reason() == [
            Optional.of(new EntryReason(BACK, SignalSource.ARBITER))
        ] * 2
        [replied, resumed]*.state()*.visit()*.decision() == [OptionalInt.of(1)] * 2
    }

    def "the next followed decision replaces the number, and the exit of the stage drops it"() {
        given:
        def first = applied(live(at(new Position.AtStage('build')))
                .handle(new RunCommand.ArbiterDecided(saying('rationale A', NEEDS_REVISION), LOOP)))

        when:
        def again = applied(escalated(first).handle(Replies.returned(saying('send it back', NEEDS_REVISION), LOOP)))

        then:
        again.state().visit().reason() == Optional.of(new EntryReason(BACK, SignalSource.HUMAN))
        again.state().visit().decision() == OptionalInt.of(2)

        and:
        again.state().visit().next(VisitOpening.ADVANCED).decision() == OptionalInt.empty()
    }

    // Scenario: pipeline/stage-transitions / A signal a stage gave names no decision
    def "a round's own signal opens a visit that names no decision, whatever the task decided before"() {
        when:
        def signalled = AttemptRecords.signalling(passed(), NEEDS_REVISION)
        def next = at(new Position.AtStage('review')).recordPassAndAdvance(signalled, LAW.findStage('review'), LAW, ExecutorVersions.none())

        then:
        next.visit().reason() == Optional.of(new EntryReason(REVIEW_REVISION, SignalSource.STAGE))
        next.visit().decision() == OptionalInt.empty()
    }

    // Scenario: pipeline/stage-transitions / A signal a stage gave names no decision
    def "an approval that follows the pending signal names no decision: #how"() {
        given: 'a gate whose passing round gave the signal'
        def passing = AttemptRecords.signalling(passed(), PLAN_INVALID)
        def held = at(new Position.AtStage('review-plan')).recordPassAndAdvance(passing, LAW_WITH_PENDING.findStage('review-plan'), LAW_WITH_PENDING, ExecutorVersions.none())
        def run = after(1, gated(held))

        when:
        def opened = applied(run.handle(command))

        then: 'the reply is recorded, and the signal is still the stage\'s'
        opened.context().decisions().size() == decisions
        opened.state().visit().reason() == Optional.of(new EntryReason(GATE_PLAN_INVALID, SignalSource.STAGE))
        opened.state().visit().decision() == OptionalInt.empty()

        where:
        how | command | decisions
        'with no reply' | new RunCommand.Approve(new Position.AwaitingApproval('review-plan'), LAW_WITH_PENDING) | 1
        'with a plain reply' | Replies.returned(saying('looks good'), LAW_WITH_PENDING) | 2
    }

    // A decision's signal is followed in the decision's own commit, so none can wait for an approval
    def "a pending signal of the source #source is refused, since no gate holds a decision's signal"() {
        when:
        new PendingSignal(PLAN_INVALID, source, [])

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == "PendingSignal.source must be stage, a decision's signal is followed when it is recorded, got ${source.wire()}"

        where:
        source << [
            SignalSource.ARBITER,
            SignalSource.HUMAN
        ]
    }
}
