package com.github.oinsio.gnomish.app.killpoint

import static com.github.oinsio.gnomish.app.SpentLimits.PLAIN_REPLY
import static com.github.oinsio.gnomish.app.SpentLimits.SCENARIO
import static com.github.oinsio.gnomish.app.SpentLimits.counted
import static com.github.oinsio.gnomish.app.SpentLimits.firedAgainAfter
import static com.github.oinsio.gnomish.app.SpentLimits.parkedOnTheLimit
import static com.github.oinsio.gnomish.app.SpentLimits.replied
import static com.github.oinsio.gnomish.app.SpentLimits.spent

import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.app.BranchHistory
import com.github.oinsio.gnomish.app.KeptBoxKill
import com.github.oinsio.gnomish.app.RunHumanActResetSpec
import com.github.oinsio.gnomish.app.SpentLimits
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.take.TakeOutcomeMapper
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.MismatchCause
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.domain.engine.fake.RoundStates
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * What a human act through the tracker does to the transition counts (FR8, design D6 of
 * add-signal-transitions), by a real {@code take} over a bare origin: the reply after a spent limit, the
 * returns of a stage's park and the returns of a gate.
 *
 * <p>Implements FR8 of add-signal-transitions (task 7.6).
 */
class TakeHumanActResetSpec extends Specification implements GateReturns {

    private static final List<String> MEDIA = ['host', 'container']

    @TempDir
    Path root

    // Scenario: pipeline/stage-transitions / A reply after a spent limit lets the rule fire again
    // Scenario: pipeline/stage-transitions / The lifetime total survives the reset
    def "FR8: a take that parked on a spent rule limit is answered in the tracker, and the rule fires again, is taken and counts one"() {
        given: 'a real take whose rule fired up to its limit and once more'
        Path argv = root.resolve("${SCENARIO}.log")
        world = takeHostWorld(root.resolve('w'), SpentLimits.law(), [], FakeAgentSupport.propertiesCapturingArgv(SCENARIO, argv), argv, [:])
        history = new BranchHistory(world.repoDir.resolveSibling('origin.git'), world.taskId)
        world.pickup()
        parked = history.tip()
        assert parkedOnTheLimit(history, 2)
        assert parkReason() == ParkReason.ESCALATION

        when: 'the human answers with no signal and returns the task'
        returnedWith(PLAIN_REPLY)
        def decided = history.after(parked).first()
        def again = firedAgainAfter(history, decided)

        then: 'the decision starts the counts over, and the rule that was refused is taken'
        replied(history, decided, 2)
        history.state(again).visit().opening() == VisitOpening.SIGNALLED
        counted(history.state(again), 1, 3)

        and: 'its limit is spent anew by the second one, and the task parks a second time'
        parkedOnTheLimit(history, 4)
        parkReports().size() == 2
        world.agentRounds.call() == 6
    }

    def "FR8: on #medium, the return of a #report.class.simpleName park at a stage with #what starts the spent counts over and keeps the lifetime total"() {
        given: 'a park reached after transitions that spent the limit'
        freshWorld(root, medium)
        land(medium, spent(RoundStates.withRound(world.tipState(), new AttemptKey(world.taskId, 'build', 0))))
        world.store.apply(world.taskId, new RunCommand.End(new RecordedOutcome.Escalated(report), TrackerWrite.OWED))
        world.tracker.park(world.ref, TakeOutcomeMapper.parkReason(report), 'stopped')
        world.store.confirmTerminalWrite(world.taskId)
        parked = history.tip()
        def before = history.state(parked)
        assert before.transitions().task() == 2

        when:
        returnedWith(replies as String[])
        def landed = history.state(history.after(parked).first())

        then:
        landed.position() == before.position()
        landed.visit() == new StageVisit(before.visit().number() + 1, opening)
        counted(landed, 0, 6)

        where:
        [medium, row] << [
            MEDIA,
            [
                [
                    new EscalationReport.AttemptsExhausted(1),
                    [],
                    VisitOpening.RESUMED
                ],
                [
                    new EscalationReport.AttemptsExhausted(1),
                    [PLAIN_REPLY],
                    VisitOpening.DECIDED
                ],
                [
                    new EscalationReport.CannotVerify(new CheckRef(0, UntrustedText.manifest('external:ci')), UntrustedText.subprocess('down'), UntrustedText.subprocess('')),
                    [],
                    VisitOpening.RESUMED
                ],
                [
                    new EscalationReport.PipelineMismatch(new MismatchCause.StaleStage(UntrustedText.branchDocument('legacy'))),
                    [],
                    VisitOpening.RESUMED
                ]
            ]
        ].combinations()
        report = row[0]
        replies = row[1]
        opening = row[2]
        what = replies.isEmpty() ? 'no reply' : 'a reply'
    }

    def "FR8: on #medium, #act at a returned checkpoint starts the spent counts over and keeps the lifetime total"() {
        given: 'a checkpoint reached after transitions that spent the limit'
        freshWorld(root, medium)
        land(medium, spent(gate))
        parkedAtCheckpoint()
        def gated = history.state(parked)
        assert gated.transitions().task() == 2

        when:
        returnedWith(replies as String[])

        then:
        left.call(gated, history.state(history.after(parked).first()))

        where:
        [medium, row] << [
            MEDIA,
            RunHumanActResetSpec.gateActs()
        ].combinations()
        act = row.act
        gate = row.gate as TaskState
        replies = row.reply == null ? [] : [row.reply]
        left = row.left
    }

    /** The round commit that leaves {@code state}; a real box round would start its counts at zero, so the container's is committed as given. */
    private void land(String medium, TaskState state) {
        if (medium == 'host') {
            world.roundCommit(state)
        } else {
            KeptBoxKill.commitRound(world.repoDir, world.taskId, state)
        }
    }
}
