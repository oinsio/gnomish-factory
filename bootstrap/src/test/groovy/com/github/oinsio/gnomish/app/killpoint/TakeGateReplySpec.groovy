package com.github.oinsio.gnomish.app.killpoint

import static com.github.oinsio.gnomish.app.GateReplies.GO_ON
import static com.github.oinsio.gnomish.app.GateReplies.MISTYPED
import static com.github.oinsio.gnomish.app.GateReplies.SEND_BACK
import static com.github.oinsio.gnomish.app.GateReplies.law
import static com.github.oinsio.gnomish.app.GateReplies.sentBack
import static com.github.oinsio.gnomish.app.GateReplies.warnings
import static com.github.oinsio.gnomish.app.HumanSignals.transitionLines

import com.github.oinsio.gnomish.app.GateReplies
import com.github.oinsio.gnomish.app.GateSignals
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * A checkpoint a human returns with a reply, picked up by a real {@code take} on both media over a bare
 * origin (rows 21, 22 and 23 of add-signal-transitions' state table; FR10, FR11, design D9, D12): the
 * reply is recorded by the approval commit and acknowledged after it, or the gate is parked again with
 * nothing written.
 *
 * <p>Implements FR10, FR11, NFR-S2 of add-signal-transitions (task 7.5). The kill windows are {@code
 * TakeGateReplyKillSpec}'s, the gate the law cannot open is {@code TakeGoneGateReplySpec}'s.
 */
class TakeGateReplySpec extends Specification implements GateReturns {

    private static final List<String> MEDIA = ['host', 'container']

    @TempDir
    Path root

    /** The state a pass of {@code build} with no signal leaves at its gate. */
    static TaskState plainPass() {
        def round = AttemptRecords.of(0, AttemptRecord.Result.PASSED, Instant.parse('2026-12-27T09:00:00Z'), [],
        ExecutorUsage.none(), [], Stop.none())
        StartStates.at('build').recordPassAndAdvance(round, law().findStage('build'), law(), ExecutorVersions.none())
    }

    // Scenario: tracker/tracker-take / Returned checkpoint is approved before the run continues
    // Scenario: tracker/tracker-take / Reply consumed on resume
    // Scenario: pipeline/stage-transitions / A reply at a gate without a signal line is recorded and approves
    def "row 21: on #medium, a checkpoint returned with a plain reply is approved in the one commit that records it, acknowledged, and continued at the exit"() {
        given:
        checkpoint(root, medium, plainPass())

        when:
        def lines = transitionLines { returnedWith(GO_ON) }
        def commits = history.after(parked)

        then: 'the approval commit is the first one, before any round of the next stage'
        history.outcome(commits.first()) == null
        history.decisionBodies(commits.first()) == [GO_ON]
        history.record(commits.first()).context().decisions()[0].author() == 'tracker'
        GateReplies.approved(history.state(parked), history.state(commits.first()))

        and: 'the reply is consumed, and one round of the next stage ran'
        world.tracker.collectDecisions(world.ref).isEmpty()
        world.agentRounds.call() == 1
        commits.every { history.decisionBodies(it) == [GO_ON] }
        lines.isEmpty()

        where:
        medium << MEDIA
    }

    // The last reply since the last acknowledge counts, as at an escalation
    // Scenario: pipeline/stage-transitions / A reply at a gate with a signal line routes the task
    def "row #row: on #medium, of several replies the last one decides, and a pending signal gives way to a human's"() {
        given:
        checkpoint(root, medium, GateSignals.passed())

        when:
        def lines = transitionLines { returnedWith(*replies) }
        def decided = history.after(parked).first()

        then: 'the last reply is the decision recorded; the acknowledge consumes the earlier ones with it'
        history.decisionBodies(history.tip()) == [replies.last()]
        landed(history.state(parked), history.state(decided))
        world.tracker.collectDecisions(world.ref).isEmpty()

        and: 'the transition is announced once'
        lines == [
            line(world.taskId, history.state(decided).visit().number())
        ]

        where:
        [
            medium,
            row,
            replies,
            landed,
            line
        ] << [
            MEDIA,
            [
                [
                    22,
                    [MISTYPED, GO_ON, SEND_BACK],
                    GateReplies.&sentBack,
                    GateReplies.&line
                ],
                [
                    21,
                    [MISTYPED, SEND_BACK, GO_ON],
                    GateSignals.&followed,
                    GateSignals.&line
                ]
            ]
        ].combinations().collect { [it[0]] + it[1] }
    }

    // Scenario: tracker/tracker-take / A returned checkpoint with a mistyped signal is parked again
    // Scenario: pipeline/stage-transitions / A mistyped signal returned through the tracker parks the gate again
    def "row 23: on #medium, a checkpoint returned with a mistyped signal is parked again with nothing written, once for each return, until the reply is corrected"() {
        given:
        checkpoint(root, medium, GateSignals.passed())

        when:
        def warned = warnings { returnedWith(MISTYPED) }

        then: 'no commit, no acknowledge, no stage'
        history.tip() == parked
        world.tracker.collectDecisions(world.ref)*.body() == [MISTYPED]
        world.agentRounds.call() == 0

        and: 'a checkpoint again, whose report names the line and the signals the gate takes'
        parkReason() == ParkReason.CHECKPOINT
        parkReports().size() == 2
        parkReports().last().contains('Signal:plan-invalid')
        parkReports().last().contains('Signal: plan-invalid')

        and:
        warned.size() == 1
        warned[0].contains('Signal:plan-invalid')

        when: 'nobody acts'
        world.takeAsSecondInstance()

        then: 'nothing loops'
        parkReports().size() == 2

        when: 'the human returns the task and corrects nothing'
        warned = warnings { returnedWith() }

        then: 'the same reply is read again, with the same answer'
        history.tip() == parked
        parkReports().size() == 3
        parkReports()[2] == parkReports()[1]
        warned.size() == 1

        when: 'the corrected reply follows'
        returnedWith(SEND_BACK)

        then:
        history.decisionBodies(history.tip()) == [SEND_BACK]
        sentBack(history.state(parked), history.state(history.after(parked).first()))
        world.tracker.collectDecisions(world.ref).isEmpty()
        world.agentRounds.call() == 1

        where:
        medium << MEDIA
    }
}
