package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.domain.engine.EntryReason
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TransitionCounts
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.TransitionLimits
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule

/**
 * The law, the states and the assertions the flow specs of a human act's reset share (FR8, design D6 of
 * add-signal-transitions). The law is one stage whose gnome gives {@code needs-revision} every round
 * ({@link #SCENARIO}) and whose rule leads back to it, twice at most since the last human act: so a run
 * spends the limit by itself and parks.
 */
final class SpentLimits {

    static final String SCENARIO = 'signal-every-round'
    static final String PLAIN_REPLY = 'Go on: the next revision settles it.'
    static final int LIMIT = 2
    static final RuleRef RULE = new RuleRef('build', new Signal('needs-revision'))

    private SpentLimits() {}

    static PipelineDefinition law() {
        def build = ParkPipelines.asking('build').findStage('build')
        new PipelineDefinition('1', build.limits(), [
            GateSignals.stage(build, AdvancementMode.AUTO, [
                new TransitionRule(RULE.signal(), 'build', [SignalSource.STAGE] as Set, OptionalInt.of(LIMIT), Optional.empty())
            ], null)
        ], null, [], [], [], TransitionLimits.DEFAULTS)
    }

    /** The park on the spent limit, whose lifetime total is {@code lifetime}. */
    static boolean parkedOnTheLimit(BranchHistory history, int lifetime) {
        def report = history.record(history.tip()).lastEscalation() as EscalationReport.TransitionStopped
        assert history.outcome(history.tip()) != null
        assert report.rule() == RULE
        assert report.reason() == EscalationReport.TransitionStopped.Reason.RULE_LIMIT
        assert report.limit() == LIMIT
        assert report.transitions().size() == LIMIT
        counted(history.state(history.tip()), LIMIT, lifetime)
    }

    /** The decision commit of the plain reply: the working counts at zero, the lifetime total kept. */
    static boolean replied(BranchHistory history, String commit, int lifetime) {
        def state = history.state(commit)
        assert history.outcome(commit) == null
        assert history.decisionBodies(commit) == [PLAIN_REPLY]
        assert state.position() == new Position.AtStage('build')
        assert state.visit().opening() == VisitOpening.DECIDED
        counted(state, 0, lifetime)
    }

    /** The first commit after {@code commit} whose lifetime total moved: the rule fired again and was taken. */
    static String firedAgainAfter(BranchHistory history, String commit) {
        int before = history.state(commit).transitions().lifetime()
        history.after(commit).find {
            history.state(it).transitions().lifetime() > before
        }
    }

    /** The state of the transition the rule took {@code count} times since the last human act. */
    static boolean counted(TaskState state, int count, int lifetime) {
        assert state.transitions().perRule() == (count == 0 ? [:] : [(RULE): count])
        assert state.transitions().task() == count
        assert state.transitions().lifetime() == lifetime
        true
    }

    /** {@code state} of a task that took {@link #LIMIT} transitions since its last human act and six in its life. */
    static TaskState spent(TaskState state) {
        def taken = (1..LIMIT).collect {
            new StageVisit(it, VisitOpening.SIGNALLED, Optional.of(new EntryReason(RULE, SignalSource.STAGE)))
        }
        new TaskState(state.position(), state.visit(), state.attemptsUsed(), state.attempts(), state.totals(), state.executorVersions(),
                state.pendingPolls(), state.consultsUsed(), TransitionCounts.recorded(taken, 6), state.pendingSignal(), state.refusedTransition())
    }
}
