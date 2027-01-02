package com.github.oinsio.gnomish.app

import static com.github.oinsio.gnomish.app.GateSignals.APPROVED
import static com.github.oinsio.gnomish.app.GateSignals.SCENARIO
import static com.github.oinsio.gnomish.app.GateSignals.followed
import static com.github.oinsio.gnomish.app.GateSignals.heldAtGate
import static com.github.oinsio.gnomish.app.GateSignals.law
import static com.github.oinsio.gnomish.app.GateSignals.line
import static com.github.oinsio.gnomish.app.HumanSignals.transitionLines

import com.github.oinsio.gnomish.adapter.git.state.TaskOutcomeDto
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * {@code gnomish run --resume} of a gate that holds a pending signal (FR11, design D7, D12 of
 * add-signal-transitions), on both lifecycle media over a bare origin: a real run's {@code manual}
 * stage passes with a signal, the resume approves the gate, and the one approval commit moves the
 * task to the rule's target, whose round runs next. The kill windows of rows 15 and 21 follow.
 * {@code GateApprovalIdentitySpec} holds the approval of a gate with no pending signal.
 *
 * <p>A container round that opened ends as an abort of its stage ({@link MismatchResumes#stageRun}).
 */
class RunGateSignalSpec extends Specification implements MismatchResumes {

    private static final String TASK = 'GATE-SIGNAL-1'
    private static final List<String> MEDIA = ['host', 'container']

    @TempDir
    Path tempDir

    // Scenario: pipeline/stage-transitions / Approval follows the pending signal
    // Scenario: pipeline/stage-transitions / A transition taken is logged once
    def "FR11: on #medium, the resume of a gate with a pending signal is one approval commit that moves the task by the rule, and the run continues at the target"() {
        given: 'a manual pass with a signal, parked at its gate'
        def m = mediumOf(medium)
        def history = new BranchHistory(m.origin(), TASK)

        when:
        def parkLines = transitionLines {
            m.park(TASK, law(), SCENARIO)
        }
        def parked = history.tip()

        then: 'the gate holds the signal, and no transition was taken'
        history.outcome(parked) instanceof TaskOutcomeDto.Paused
        heldAtGate(history.state(parked))
        parkLines.isEmpty()

        when:
        ResumeEnd end = null
        def lines = transitionLines {
            end = m.resume(TASK, law(), 'plain-round', null)
        }
        def approval = history.after(parked).first()

        then: 'the approval commit clears the park and carries the whole transition'
        history.subject(approval) == APPROVED
        history.outcome(approval) == null
        history.decisionBodies(approval) == []
        followed(history.state(parked), history.state(approval))

        and: 'the target stage ran next, under the one approval'
        stageRun(end) == 'revise'
        approvals(history, parked) == 1

        and:
        lines == [
            line(TASK, history.state(approval).visit().number())
        ]

        where:
        medium << MEDIA
    }

    // NFR-R1, the window of row 15: the signal rides the round commit, so the lost park loses nothing
    def "NFR-R1: on #medium, a run killed after the round commit of a signalled gate, before its park, is approved once by the next resume, which follows the signal"() {
        given:
        def m = mediumOf(medium)
        m.parkKilled(TASK, law(), SCENARIO)
        def history = new BranchHistory(m.origin(), TASK)
        def killed = history.tip()

        expect: 'the frozen state: the gate and its signal, no outcome'
        history.outcome(killed) == null
        heldAtGate(history.state(killed))

        when: 'two resumes die as the round of the target opens'
        def lines = transitionLines {
            assert resumedTwiceToTheRound(m, history, TASK, law()) == 'revise'
        }
        def approval = history.after(killed).first()

        then: 'the first one approved the gate, the second wrote nothing'
        history.subject(approval) == APPROVED
        followed(history.state(killed), history.state(approval))
        lines == [
            line(TASK, history.state(approval).visit().number())
        ]

        when:
        def end = m.resume(TASK, law(), 'plain-round', null)

        then:
        approvals(history, killed) == 1
        stageRun(end) == 'revise'
        history.state(history.tip()).transitions() == history.state(approval).transitions()

        where:
        medium << MEDIA
    }

    // NFR-R1, the window of row 21: the approval commit is the whole transition, so the pickup only continues it
    // Scenario: pipeline/stage-transitions / A recovered transition is not logged again
    // Scenario: pipeline/stage-transitions / A second recovery pass changes nothing
    def "NFR-R1: on #medium, a resume killed after the approval commit is continued at the target by the next one, which approves nothing and takes no second transition"() {
        given:
        def m = mediumOf(medium)
        m.park(TASK, law(), SCENARIO)
        def history = new BranchHistory(m.origin(), TASK)
        def parked = history.tip()

        when:
        m.resumeKilledAt(ResumeKill.AFTER_RETURN, TASK, law(), 'plain-round', null)

        then:
        thrown(RunKills.SimulatedKill)
        history.after(parked).size() == 1
        def killed = history.tip()
        followed(history.state(parked), history.state(killed))

        when: 'two resumes die as the round of the target opens, and a third lives'
        ResumeEnd end = null
        def lines = transitionLines {
            assert resumedTwiceToTheRound(m, history, TASK, law()) == 'revise'
            end = m.resume(TASK, law(), 'plain-round', null)
        }

        then:
        stageRun(end) == 'revise'
        approvals(history, parked) == 1
        history.state(history.tip()).transitions() == history.state(killed).transitions()
        lines.isEmpty()

        where:
        medium << MEDIA
    }

    private static int approvals(BranchHistory history, String since) {
        history.after(since).count {
            history.subject(it) == APPROVED
        } as int
    }
}
