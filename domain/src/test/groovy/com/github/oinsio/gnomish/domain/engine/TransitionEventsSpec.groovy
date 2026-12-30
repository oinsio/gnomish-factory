package com.github.oinsio.gnomish.domain.engine

import static com.github.oinsio.gnomish.domain.engine.TransitionCountsSpec.GATE_PLAN_INVALID
import static com.github.oinsio.gnomish.domain.engine.TransitionCountsSpec.LAW
import static com.github.oinsio.gnomish.domain.engine.TransitionCountsSpec.LIMITS
import static com.github.oinsio.gnomish.domain.engine.TransitionCountsSpec.NEEDS_REVISION
import static com.github.oinsio.gnomish.domain.engine.TransitionCountsSpec.PLAN_INVALID
import static com.github.oinsio.gnomish.domain.engine.TransitionCountsSpec.REPLAN
import static com.github.oinsio.gnomish.domain.engine.TransitionCountsSpec.REVIEW_REPLAN
import static com.github.oinsio.gnomish.domain.engine.TransitionCountsSpec.REVIEW_REVISION
import static com.github.oinsio.gnomish.domain.engine.TransitionCountsSpec.at
import static com.github.oinsio.gnomish.domain.engine.TransitionCountsSpec.decision
import static com.github.oinsio.gnomish.domain.engine.TransitionCountsSpec.live
import static com.github.oinsio.gnomish.domain.engine.TransitionCountsSpec.parked

import com.github.oinsio.gnomish.domain.engine.fake.Replies
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.TransitionLimits
import spock.lang.Specification

/**
 * NFR-O1 of add-signal-transitions: {@link TransitionEvents#taken}, the one reading of whether a
 * landed write took a signalled transition, over the states {@link TaskRun#handle} answers — the
 * arbiter's decision (row 17), a reply on a park (row 19) and a reply at a gate (row 22) — and over
 * the writes that take none: an ordinary decision, a refused signal that holds the state, and a
 * pickup that continues from a recorded transition.
 */
class TransitionEventsSpec extends Specification {

    private static TaskState applied(TaskRun before, RunCommand command) {
        (before.handle(command) as RunChange.Applied).run().state()
    }

    /** A park that leaves no question open, so a return with no reply is allowed. */
    private static TaskRun exhausted(TaskState state) {
        def report = new EscalationReport.AttemptsExhausted(3)
        new TaskRun(TransitionCountsSpec.CONTEXT, state, new RecordedOutcome.Escalated(report), report, true)
    }

    // Scenario: pipeline/stage-transitions / A transition taken is logged once
    def "NFR-O1: a decision whose signal moved the task (#row) is one event naming the task, the rule, the source, the target and the visit"() {
        given:
        def after = applied(before, command)

        expect:
        TransitionEvents.taken('TASK-1', before.state(), after) ==
                Optional.of(new EngineEvent.TransitionTaken('TASK-1', new EntryReason(rule, source), target, 5))

        where:
        row | before | command | rule | source | target
        'row 17, the arbiter' | live(at(new Position.AtStage('review'))) | new RunCommand.ArbiterDecided(decision(REPLAN), LAW) | REVIEW_REPLAN | SignalSource.ARBITER | 'plan'
        'row 19, a reply on a park' | parked(at(new Position.AtStage('review'))) | Replies.returned(decision(NEEDS_REVISION), LAW) | REVIEW_REVISION | SignalSource.HUMAN | 'implement'
        'row 22, a reply at a gate' | parked(at(new Position.AwaitingApproval('review-plan'))) | Replies.returned(decision(PLAN_INVALID), LAW) | GATE_PLAN_INVALID | SignalSource.HUMAN | 'revise-plan'
    }

    def "NFR-O1: a decision that gives no signal with a rule opens a decided visit and takes no transition"() {
        given:
        def before = at(new Position.AtStage('review'))

        expect:
        TransitionEvents.taken('TASK-1', before, applied(live(before), new RunCommand.ArbiterDecided(decision(null), LAW))).isEmpty()
    }

    def "NFR-O1: a signal a limit refused holds the state, so no transition is taken"() {
        given: 'a rule limit of one, already spent by the two earlier transitions of the rule'
        def tight = new PipelineDefinition('1', LIMITS, LAW.stages(), null, [], [], LAW.sideStages(), new TransitionLimits(1, 15))
        def before = at(new Position.AtStage('review'))

        expect:
        TransitionEvents.taken('TASK-1', before, applied(live(before), new RunCommand.ArbiterDecided(decision(NEEDS_REVISION), tight))).isEmpty()
    }

    // Scenario: pipeline/stage-transitions / A recovered transition is not logged again
    def "NFR-O1: a pickup that continues from a recorded transition compares the state with itself and takes none"() {
        given: 'the state the transition commit recorded'
        def recorded = applied(live(at(new Position.AtStage('review'))), new RunCommand.ArbiterDecided(decision(REPLAN), LAW))

        expect:
        recorded.visit().opening() == VisitOpening.SIGNALLED
        TransitionEvents.taken('TASK-1', recorded, recorded).isEmpty()
    }

    // The visit keeps the entry reason (D13) and has a number of its own, so only its opening says it is no transition
    def "NFR-O1: a #act after an arbiter's signal takes no second transition, though its visit keeps the reason"() {
        given:
        def moved = applied(live(at(new Position.AtStage('review'))), new RunCommand.ArbiterDecided(decision(REPLAN), LAW))

        when:
        def later = applied(before.call(moved), command)

        then:
        later.visit() == new StageVisit(6, opening, Optional.of(new EntryReason(REVIEW_REPLAN, SignalSource.ARBITER)), OptionalInt.of(1))
        TransitionEvents.taken('TASK-1', moved, later).isEmpty()

        where:
        act | before | command | opening
        'bare return' | { TaskState it ->
            exhausted(it)
        } | new RunCommand.ReturnWithoutReply() | VisitOpening.RESUMED
        'reply with no signal' | { TaskState it ->
            parked(it)
        } | Replies.returned(decision(null), LAW) | VisitOpening.DECIDED
        'decision with no signal' | { TaskState it ->
            live(it)
        } | new RunCommand.ArbiterDecided(decision(null), LAW) | VisitOpening.DECIDED
    }

    def "NFR-O1: a signalled visit read at no stage names no target and is no event"() {
        given: 'a signalled visit recorded at the pipeline end, which no transition leads to'
        def before = at(new Position.AtStage('review'))
        def reason = new EntryReason(REVIEW_REPLAN, SignalSource.ARBITER)
        def after = new TaskState(new Position.PipelineEnd(), new StageVisit(5, VisitOpening.SIGNALLED, Optional.of(reason), OptionalInt.of(1)), 0, [],
        UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0, before.transitions())

        expect:
        TransitionEvents.taken('TASK-1', before, after).isEmpty()
    }
}
