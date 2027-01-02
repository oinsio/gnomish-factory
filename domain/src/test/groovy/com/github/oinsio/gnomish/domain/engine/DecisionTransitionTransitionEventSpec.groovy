package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule

/**
 * NFR-O1 of add-signal-transitions on the engine's decision path (row 17): an arbiter's decision
 * whose signal the decision commit turned into a transition leaves through the event stream as one
 * {@link EngineEvent.TransitionTaken}, emitted after that commit; a decision that took none emits
 * none, and a pickup that continues from the recorded transition emits none again. The line the
 * event becomes is the logging listener's, read in {@code :application}'s {@code
 * LoggingEventListenerTransitionSpec}.
 *
 * <p>The decision port is the one that turns a decision into a transition ({@link TaskRun#handle}
 * behind it); until the consult carries a signal (tasks 7.2, 7.3) the engine builds none, so the
 * port here answers with the run a signalled decision lands.
 */
class DecisionTransitionTransitionEventSpec extends DecisionTransitionSpecBase {

    static final EntryReason AGAIN = new EntryReason(new RuleRef('plan', new Signal('again')), SignalSource.ARBITER)

    /** The pipeline whose law holds the rule of {@link #AGAIN}, as a pickup of the transition reads it (FR15). */
    static final PipelineDefinition RULED = pipeline(ruled(stage('plan')))

    private static StageDefinition ruled(StageDefinition plan) {
        new StageDefinition(plan.name(), plan.purpose(), plan.inputs(), plan.outputs(), plan.executor(), plan.instructionsRef(),
                plan.verify(), plan.limits(), plan.advancement(), plan.allowsProtected(), plan.decisions(), [
                    new TransitionRule(AGAIN.rule().signal(), 'plan', [AGAIN.source()] as Set, OptionalInt.empty(), Optional.empty())
                ], Optional.empty())
    }

    /** An arbiter whose decision commit lands the signalled transition of {@link #AGAIN} back to plan. */
    ScriptedArbiter signalling() {
        new ScriptedArbiter(persistence) {
                    @Override
                    TaskRun record(String taskId, Decision decision, PipelineDefinition definition) {
                        def applied = super.record(taskId, decision, definition)
                        def moved = persistence.entries.last().state.signalled(
                                new PositionChoice.Chosen(new Position.AtStage('plan'), AGAIN), 1)
                        new TaskRun(applied.context(), moved, null, null, false)
                    }
                }
    }

    private List<EngineEvent.TransitionTaken> taken() {
        listener.events.findAll {
            it instanceof EngineEvent.TransitionTaken
        } as List<EngineEvent.TransitionTaken>
    }

    // Scenario: pipeline/stage-transitions / A transition taken is logged once
    def "NFR-O1: an arbiter's decision the commit turned into a transition emits one event after the commit"() {
        given:
        def signaller = signalling()
        signaller.outcomes << decided()
        executor.scripted << asks()
        executor.scripted << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])

        when:
        def outcome = new Engine().run(pipeline(stage('plan')), CONTEXT, TaskState.atStart(pipeline(stage('plan'))), WORKSPACE,
                portsWith(signaller))

        then:
        outcome instanceof TaskOutcome.Completed
        taken() == [
            new EngineEvent.TransitionTaken('TASK-1', AGAIN, 'plan', 2)
        ]

        and: 'it follows the asking round and precedes the next round'
        def index = listener.events.indexOf(taken()[0])
        listener.events.findIndexOf {
            it instanceof EngineEvent.AttemptFinished
        } <index
        listener.events.findLastIndexOf {
            it instanceof EngineEvent.AttemptStarted
        } > index
    }

    def "NFR-O1: a decision that opens a decided visit takes no transition and emits none"() {
        given:
        executor.scripted << asks()
        executor.scripted << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])
        arbiter.outcomes << decided()

        when:
        def outcome = run(pipeline(stage('plan')))

        then:
        outcome instanceof TaskOutcome.Completed
        arbiter.recorded.size() == 1
        taken().isEmpty()
    }

    // Scenario: pipeline/stage-transitions / A recovered transition is not logged again
    def "NFR-O1: a pickup that continues from a recorded transition writes no second event for it"() {
        given: 'the live run took the transition, announced it once, and its recorded state'
        def signaller = signalling()
        signaller.outcomes << decided()
        executor.scripted << asks()
        executor.scripted << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])
        new Engine().run(RULED, CONTEXT, TaskState.atStart(RULED), WORKSPACE, portsWith(signaller))
        assert taken().size() == 1
        def recorded = signaller.recorded[0]
        def moved = persistence.entries[0].state.signalled(new PositionChoice.Chosen(new Position.AtStage('plan'), AGAIN), 1)

        and: 'the next pickup will pass'
        executor.scripted << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])

        when: 'a pickup continues from the recorded transition'
        def outcome = new Engine().run(RULED, CONTEXT.withDecision(recorded.decision as Decision), moved,
                WORKSPACE, portsWith(signaller))

        then:
        outcome instanceof TaskOutcome.Completed
        signaller.recorded.size() == 1
        signaller.consults.size() == 1
        taken().size() == 1
    }
}
