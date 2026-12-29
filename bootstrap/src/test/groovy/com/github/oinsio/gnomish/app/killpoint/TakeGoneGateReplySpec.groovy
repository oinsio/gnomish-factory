package com.github.oinsio.gnomish.app.killpoint

import static com.github.oinsio.gnomish.app.GateReplies.GO_ON
import static com.github.oinsio.gnomish.app.GateReplies.MISTYPED
import static com.github.oinsio.gnomish.app.GateReplies.SEND_BACK
import static com.github.oinsio.gnomish.app.GateReplies.law
import static com.github.oinsio.gnomish.app.GateReplies.sentBack
import static com.github.oinsio.gnomish.app.GateReplies.stageGone
import static com.github.oinsio.gnomish.app.GateReplies.warnings
import static com.github.oinsio.gnomish.app.HumanSignals.transitionLines

import com.github.oinsio.gnomish.adapter.git.state.TaskOutcomeDto
import com.github.oinsio.gnomish.app.GateReplies
import com.github.oinsio.gnomish.app.GateSignals
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * A gate the law cannot open any more, returned with a reply and picked up by a real {@code take} on both
 * media over a bare origin (design D25 of add-signal-transitions). The reply is read after the checkpoint
 * and after the mismatch alike: a signal of the law moves the task, anything else is recorded nowhere,
 * stays pending, and is read by the return that follows the fix. The kill windows are {@code
 * TakeGoneGateReplyKillSpec}'s.
 *
 * <p>Implements FR11, FR15, NFR-R1 of add-signal-transitions (task 7.5a).
 */
class TakeGoneGateReplySpec extends Specification implements GateReturns {

    private static final List<String> MEDIA = ['host', 'container']
    private static final String OFFERED = 'A reply may name one of these signals on its first line:\nSignal: plan-invalid'

    /** What a park on {@code take} leaves on the branch: the outcome, then the receipt of its tracker write. */
    private static final List<String> PARKED = [
        'gnomish: task escalated',
        'gnomish: task write-confirmed'
    ]

    @TempDir
    Path root

    // Scenario: pipeline/stage-transitions / A reply's signal replaces a pending signal whose rule is gone
    // Scenario: pipeline/stage-transitions / A reply to the mismatch report of a gate is read
    def "row 22: on #medium, the return of the #park park with a signal of the law moves the task, though the pending signal lost its rule"() {
        given:
        goneGate(root, medium, park == 'mismatch')

        when:
        def lines = transitionLines { returnedWith(SEND_BACK) }
        def decided = history.after(parked).first()

        then: 'the one decision commit comes first: no mismatch was raised'
        history.decisionBodies(decided) == [SEND_BACK]
        history.outcome(decided) == null
        sentBack(history.state(parked), history.state(decided))
        history.after(parked).every {
            history.decisionBodies(it) == [SEND_BACK]
        }

        and: 'the reply is consumed, one round of the target ran, and the transition is announced once'
        pendingReplies().isEmpty()
        world.agentRounds.call() == 1
        lines == [
            GateReplies.line(world.taskId, history.state(decided).visit().number())
        ]

        where:
        [medium, park] << [
            MEDIA,
            ['checkpoint', 'mismatch']
        ].combinations()
    }

    // Scenario: pipeline/stage-transitions / A reply to the mismatch report of a gate is read
    def "on #medium, the mismatch report of a gate names the signals a human may give there"() {
        when:
        goneGate(root, medium, true)

        then:
        parkReports().last().contains('needs-revision')
        parkReports().last().contains(OFFERED)

        where:
        medium << MEDIA
    }

    // Scenario: pipeline/stage-transitions / A reply with no signal does not open a gate whose pending rule is gone
    // Scenario: pipeline/stage-transitions / A parked mismatch continues when the rule is back
    def "on #medium, a reply with no signal at a gate whose pending signal lost its rule stays pending, once per return, and approves the gate once the rule is back"() {
        given:
        goneGate(root, medium, false)

        when:
        returnedWith(GO_ON)
        def mismatched = history.tip()

        then: 'the mismatch park and its receipt are the only commits; the reply is neither recorded nor acknowledged'
        history.after(parked).collect { history.subject(it) } == PARKED
        history.outcome(mismatched) instanceof TaskOutcomeDto.Escalated
        history.decisionBodies(mismatched) == []
        history.state(mismatched) == history.state(parked)
        parkReason() == ParkReason.INFRA
        pendingReplies() == [GO_ON]
        world.agentRounds.call() == 0

        when: 'the human returns the task, the law unchanged'
        returnedWith()

        then: 'the same answer: the new tracker park and its receipt are on the branch, the reply is not'
        history.after(mismatched).collect { history.subject(it) } == PARKED
        history.decisionBodies(history.tip()) == []
        def again = history.tip()
        parkReason() == ParkReason.INFRA
        parkReports().size() == 3
        pendingReplies() == [GO_ON]

        when: 'the rule is back, and the human returns the task'
        world.secondUnderLaw.call(law())
        returnedWith()
        def approval = history.after(again).first()

        then: 'the reply that waited is the approval, with no checkpoint in between'
        history.decisionBodies(approval) == [GO_ON]
        GateSignals.followed(history.state(again), history.state(approval))
        pendingReplies().isEmpty()
        world.agentRounds.call() == 1

        where:
        medium << MEDIA
    }

    // Row 23 holds; the park says what is true: no approval could open this gate
    // Scenario: pipeline/stage-transitions / A misspelt signal line at a gate whose pending rule is gone parks as the mismatch
    def "row 23: on #medium, a mistyped signal at the #park park of a gate whose pending signal lost its rule writes nothing and parks as the mismatch, naming the line"() {
        given:
        goneGate(root, medium, park == 'mismatch')

        when:
        def warned = warnings { returnedWith(MISTYPED) }

        then:
        history.tip() == parked
        pendingReplies() == [MISTYPED]
        world.agentRounds.call() == 0
        warned.count { it.startsWith('[GF228]') } == 1

        and:
        parkReason() == ParkReason.INFRA
        parkReports().last().contains('Signal:plan-invalid')
        parkReports().last().contains("after stage 'build'")
        parkReports().last().contains('needs-revision')
        parkReports().last().contains(OFFERED)
        !parkReports().last().contains('approves the checkpoint and is recorded')

        when: 'the corrected reply follows'
        returnedWith(SEND_BACK)

        then:
        history.decisionBodies(history.tip()) == [SEND_BACK]
        sentBack(history.state(parked), history.state(history.after(parked).first()))

        where:
        [medium, park] << [
            MEDIA,
            ['checkpoint', 'mismatch']
        ].combinations()
    }

    def "on #medium, a gate whose stage left the pipeline parks as the mismatch whatever the reply says: '#reply'"() {
        given:
        checkpoint(root, medium, pending ? GateSignals.passed() : TakeGateReplySpec.plainPass())
        world.secondUnderLaw.call(stageGone())

        when:
        returnedWith(reply)

        then:
        history.after(parked).collect { history.subject(it) } == PARKED
        history.outcome(history.tip()) instanceof TaskOutcomeDto.Escalated
        history.state(history.tip()) == history.state(parked)
        parkReason() == ParkReason.INFRA
        !parkReports().last().contains('A reply may name')
        pendingReplies() == [reply]
        world.agentRounds.call() == 0

        where:
        [medium, pending, reply] << [
            MEDIA,
            [true, false],
            [GO_ON, SEND_BACK, MISTYPED]
        ].combinations()
    }
}
