package com.github.oinsio.gnomish.app.killpoint

import com.github.oinsio.gnomish.app.BranchHistory
import com.github.oinsio.gnomish.app.GateSignals
import com.github.oinsio.gnomish.app.ParkPipelines
import com.github.oinsio.gnomish.domain.engine.*
import com.github.oinsio.gnomish.domain.engine.fake.Replies
import com.github.oinsio.gnomish.domain.pipeline.*
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * Identity spec of the single-owner row "{@code StageVisit.decision}" (design D13 as amended, D16 of
 * add-signal-transitions; {@code testing.md}, "Invariant specs across a flow"): the number a visit
 * records on the branch at origin names, in the decision list the same commit holds, the decision whose
 * signal sent the task to its stage. The task stands at one stage whose rule leads back to it, so a
 * search of the list by stage and signal would answer with the refused decision instead.
 *
 * <p>The lifecycle writers are the real ones of both media over a bare origin; every command goes
 * through them as the engine and the resume paths hand it over.
 *
 * <p>Implements FR12 of add-signal-transitions (task 7.6b).
 */
class VisitDecisionFlowSpec extends Specification implements TakeKillPointWorlds {

    private static final Signal AGAIN = new Signal('again')
    private static final RuleRef RULE = new RuleRef('build', AGAIN)

    @TempDir
    Path root

    TakeKillPointWorld world
    BranchHistory history

    /** One stage whose rule leads back to it, for the arbiter and a human, once between human acts. */
    private static PipelineDefinition law() {
        def build = ParkPipelines.asking('build').findStage('build')
        new PipelineDefinition('1', build.limits(), [
            GateSignals.stage(build, AdvancementMode.AUTO, [
                new TransitionRule(AGAIN, 'build', [
                    SignalSource.ARBITER,
                    SignalSource.HUMAN
                ] as Set, OptionalInt.of(1), Optional.of('do it again'))
            ], null)
        ], null, [], [], [], TransitionLimits.DEFAULTS)
    }

    // Scenario: git/git-task-persistence / The decision number round-trips
    // Scenario: git/git-task-persistence / A returned visit keeps the decision number
    def "FR12: on #medium, the visit names the decision that was followed, over a refused one, a reply and bare returns"() {
        given:
        world = medium == 'host' ? takeHostWorld(root.resolve('w'), law()) : takeContainerWorld(root.resolve('w'), law())
        history = new BranchHistory(world.repoDir.resolveSibling('origin.git'), world.taskId)

        when: 'the arbiter gives the signal, and the transition is taken'
        applied(new RunCommand.ArbiterDecided(decision('rationale A', AGAIN), world.definition))

        then:
        explained(VisitOpening.SIGNALLED, SignalSource.ARBITER, 1, 'rationale A')

        when: 'it gives the same signal again, and the limit refuses it'
        applied(new RunCommand.ArbiterDecided(decision('rationale B', AGAIN), world.definition))

        then: 'the branch holds both decisions, and the visit still names the first'
        history.state(history.tip()).refusedTransition().present
        history.decisionBodies(history.tip()) == ['rationale A', 'rationale B']
        explained(VisitOpening.SIGNALLED, SignalSource.ARBITER, 1, 'rationale A')

        when: 'a human replies with no signal'
        parked()
        applied(Replies.returned(decision('go on', null), world.definition))

        then:
        explained(VisitOpening.DECIDED, SignalSource.ARBITER, 1, 'rationale A')

        when: 'the task is returned with no reply'
        parked()
        applied(new RunCommand.ReturnWithoutReply())

        then:
        explained(VisitOpening.RESUMED, SignalSource.ARBITER, 1, 'rationale A')

        when: 'a human replies with the signal'
        parked()
        applied(Replies.returned(decision('once more', AGAIN), world.definition))

        then:
        explained(VisitOpening.SIGNALLED, SignalSource.HUMAN, 4, 'once more')

        when:
        parked()
        applied(new RunCommand.ReturnWithoutReply())

        then:
        explained(VisitOpening.RESUMED, SignalSource.HUMAN, 4, 'once more')

        where:
        medium << ['host', 'container']
    }

    private void applied(RunCommand command) {
        assert world.store.apply(world.taskId, command) instanceof RunChange.Applied
    }

    private void parked() {
        applied(new RunCommand.End(new RecordedOutcome.Escalated(new EscalationReport.AttemptsExhausted(1)), TrackerWrite.NONE))
    }

    private static Decision decision(String body, Signal signal) {
        new Decision(body, 'build', 'someone', null, null, DecisionScope.TASK, null, Optional.ofNullable(signal))
    }

    /** The visit at origin's tip: how it was opened, whose signal explains it, and which decision of the same commit gave it. */
    private boolean explained(VisitOpening opening, SignalSource source, int number, String body) {
        def tip = history.tip()
        def visit = history.state(tip).visit()
        assert visit.opening() == opening
        assert visit.reason() == Optional.of(new EntryReason(RULE, source))
        assert visit.decision() == OptionalInt.of(number)
        assert history.decisionBodies(tip)[number - 1] == body
        true
    }
}
