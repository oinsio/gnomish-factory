package com.github.oinsio.gnomish.app

import static com.github.oinsio.gnomish.app.GateReplies.GO_ON
import static com.github.oinsio.gnomish.app.GateReplies.SEND_BACK
import static com.github.oinsio.gnomish.app.SpentLimits.PLAIN_REPLY
import static com.github.oinsio.gnomish.app.SpentLimits.SCENARIO
import static com.github.oinsio.gnomish.app.SpentLimits.counted
import static com.github.oinsio.gnomish.app.SpentLimits.firedAgainAfter
import static com.github.oinsio.gnomish.app.SpentLimits.parkedOnTheLimit
import static com.github.oinsio.gnomish.app.SpentLimits.replied
import static com.github.oinsio.gnomish.app.SpentLimits.spent

import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * What a human act under {@code gnomish run --resume} does to the transition counts (FR8, design D6 of
 * add-signal-transitions), on both lifecycle media over a bare origin: the working counts start over at
 * zero, the lifetime total is kept, and a rule whose limit was spent fires again. The bare return of a
 * stage's park is asserted by {@link MismatchResumes#returned}.
 *
 * <p>Implements FR8 of add-signal-transitions (task 7.6).
 */
class RunHumanActResetSpec extends Specification implements MismatchResumes {

    private static final String TASK = 'RESET-1'
    private static final List<String> MEDIA = ['host', 'container']

    @TempDir
    Path tempDir

    // Scenario: pipeline/stage-transitions / A reply after a spent limit lets the rule fire again
    // Scenario: pipeline/stage-transitions / The lifetime total survives the reset
    def "FR8: on #medium, a task parked on a spent rule limit is answered, and the rule fires again, is taken and counts one"() {
        given: 'a real run whose rule fired up to its limit and once more'
        def m = mediumOf(medium)
        m.park(TASK, SpentLimits.law(), SCENARIO)
        def history = new BranchHistory(m.origin(), TASK)
        def parked = history.tip()
        assert parkedOnTheLimit(history, 2)

        when: 'the human answers with no signal'
        m.resume(TASK, SpentLimits.law(), SCENARIO, PLAIN_REPLY)
        def decided = history.after(parked).first()

        then:
        replied(history, decided, 2)

        when: 'the rounds of the answered task; a resumed box of the scripted docker closes none, so a local box runs them'
        if (m instanceof ContainerContinuationMedium) {
            m.drive(TASK, SpentLimits.law(), FakeAgentSupport.propertiesFor(SCENARIO), history.record(decided).context(), history.state(decided))
        }
        def again = firedAgainAfter(history, decided)

        then: 'the rule that was refused before the reply is taken, and counts from the reply'
        history.state(again).visit().opening() == VisitOpening.SIGNALLED
        counted(history.state(again), 1, 3)

        and: 'its limit is spent anew by the second one'
        counted(history.state(history.tip()), 2, 4)

        where:
        medium << MEDIA
    }

    def "FR8: on #medium, #act at a gate starts the spent counts over and keeps the lifetime total"() {
        given: 'a gate reached after transitions that spent the limit'
        def m = mediumOf(medium)
        def gated = spent(gate)
        m.record(TASK, gated)
        def history = new BranchHistory(m.origin(), TASK)
        def recorded = history.tip()
        assert history.state(recorded).transitions().task() == 2

        when:
        m.resume(TASK, GateReplies.law(), 'plain-round', decision)

        then: 'counts of zero, or of the one transition the act itself takes, over a total of six'
        left.call(gated, history.state(history.after(recorded).first()))

        where:
        [medium, row] << [MEDIA, gateActs()].combinations()
        act = row.act
        gate = row.gate as TaskState
        decision = row.reply
        left = row.left
    }

    /** Every human act that opens a gate, with the assertion of the state it leaves. */
    static List<Map> gateActs() {
        def plain = GateSignals.passed().with {
            new TaskState(it.position(), it.visit(), it.attemptsUsed(), it.attempts(), it.totals(), it.executorVersions(), [], 0, it.transitions())
        }
        def pending = GateSignals.passed()
        [
            [act: 'a bare approval', gate: plain, reply: null, left: GateReplies.&approved],
            [act: 'a plain reply', gate: plain, reply: GO_ON, left: GateReplies.&approved],
            [act: 'a bare approval that follows the pending signal', gate: pending, reply: null, left: GateSignals.&followed],
            [act: 'a plain reply that lets the pending signal go', gate: pending, reply: GO_ON, left: GateSignals.&followed],
            [act: 'a reply with a signal', gate: pending, reply: SEND_BACK, left: GateReplies.&sentBack]
        ]
    }
}
