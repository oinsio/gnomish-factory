package com.github.oinsio.gnomish.app

import static com.github.oinsio.gnomish.app.GateReplies.GO_ON
import static com.github.oinsio.gnomish.app.GateReplies.MISTYPED
import static com.github.oinsio.gnomish.app.GateReplies.SEND_BACK
import static com.github.oinsio.gnomish.app.GateReplies.law
import static com.github.oinsio.gnomish.app.GateReplies.pendingRuleGone
import static com.github.oinsio.gnomish.app.GateReplies.sentBack
import static com.github.oinsio.gnomish.app.GateReplies.stageGone
import static com.github.oinsio.gnomish.app.GateReplies.warnings
import static com.github.oinsio.gnomish.app.HumanSignals.transitionLines

import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.MismatchCause
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * {@code gnomish run --resume --decision} of a gate the law cannot open any more, because the operator
 * removed the rule of the pending signal or the gate's stage (design D25 of add-signal-transitions), on
 * both lifecycle media over a bare origin. A signal the law still gives a human is followed; everything
 * else is recorded nowhere, and the output says so.
 *
 * <p>Implements FR11, FR15, NFR-R1 of add-signal-transitions (task 7.5a).
 */
class RunGoneGateReplySpec extends Specification implements MismatchResumes {

    private static final String TASK = 'GONE-GATE-1'
    private static final List<String> MEDIA = ['host', 'container']
    private static final String PLAIN = 'plain-round'
    private static final String OFFERED = 'A reply may name one of these signals on its first line:\nSignal: plan-invalid'

    @TempDir
    Path tempDir

    ContinuationMedium m
    BranchHistory history
    String parked

    /** The checkpoint of {@code build} with its signal pending, returned once without a reply when {@code asMismatch}. */
    private void atGate(String medium, boolean asMismatch = false) {
        m = mediumOf(medium)
        m.park(TASK, law(), GateSignals.SCENARIO)
        if (asMismatch) {
            m.resume(TASK, pendingRuleGone(), PLAIN, null)
        }
        history = new BranchHistory(m.origin(), TASK)
        parked = history.tip()
    }

    // Scenario: pipeline/stage-transitions / A reply's signal replaces a pending signal whose rule is gone
    // Scenario: pipeline/stage-transitions / A transition taken is logged once
    def "row 22: on #medium, a --decision with a signal of the law moves a #park gate whose pending signal lost its rule"() {
        given:
        atGate(medium, park == 'mismatched')

        when:
        ResumeEnd end = null
        def lines = transitionLines {
            end = m.resume(TASK, pendingRuleGone(), PLAIN, SEND_BACK)
        }
        def decided = history.after(parked).first()

        then: 'the first commit is the decision, so no mismatch was raised'
        history.decisionBodies(decided) == [SEND_BACK]
        history.outcome(decided) == null
        sentBack(history.state(parked), history.state(decided))
        stageRun(end) == 'rethink'
        !end.printed.contains('was not recorded')
        lines == [
            GateReplies.line(TASK, history.state(decided).visit().number())
        ]

        where:
        [medium, park] << [
            MEDIA,
            ['paused', 'mismatched']
        ].combinations()
    }

    // Scenario: pipeline/stage-transitions / A reply with no signal does not open a gate whose pending rule is gone
    // Scenario: cli/manual-run / A decision a mismatch at a gate did not record is named
    // Scenario: cli/manual-run / A returned pipeline mismatch that still holds parks again
    def "on #medium, a --decision with no signal line at a gate whose pending signal lost its rule exits 10, and the output says after the report that it was not recorded"() {
        given:
        atGate(medium)

        when:
        def end = m.resume(TASK, pendingRuleGone(), PLAIN, GO_ON)

        then: 'the mismatch, its signals and the return path, then the decision that was lost'
        reportOf(end) == new EscalationReport.PipelineMismatch(new MismatchCause.RuleGone(GateSignals.PENDING_RULE))
        new RunExitCodeMapper().getExitCode(end.stop) == 10
        end.printed.contains(OFFERED + '\nTo continue: ')
        end.printed.endsWith(PauseContinuation.DECISION_NOT_RECORDED + '\n')
        end.printed.count(PauseContinuation.DECISION_NOT_RECORDED) == 1

        and: 'the park is the one commit, and it records no decision'
        history.after(parked).size() == 1
        history.decisionBodies(history.tip()) == []
        history.state(history.tip()) == history.state(parked)

        when: 'the decision is given again, the law unchanged'
        def mismatched = history.tip()
        end = m.resume(TASK, pendingRuleGone(), PLAIN, GO_ON)

        then: 'the park stands, so nothing is written'
        new RunExitCodeMapper().getExitCode(end.stop) == 10
        end.printed.contains(PauseContinuation.DECISION_NOT_RECORDED)
        history.tip() == mismatched

        when: 'the rule is back, and the decision is given again as the output asked'
        m.resume(TASK, law(), PLAIN, GO_ON)
        def approval = history.after(mismatched).first()

        then:
        history.decisionBodies(approval) == [GO_ON]
        GateSignals.followed(history.state(mismatched), history.state(approval))

        where:
        medium << MEDIA
    }

    // Scenario: pipeline/stage-transitions / A pending signal with no rule parks at approval
    def "on #medium, a bare resume of such a gate names no decision, since none was given"() {
        given:
        atGate(medium)

        when:
        def end = m.resume(TASK, pendingRuleGone(), PLAIN, null)

        then:
        new RunExitCodeMapper().getExitCode(end.stop) == 10
        end.printed.contains(OFFERED)
        !end.printed.contains('was not recorded')

        where:
        medium << MEDIA
    }

    // The stage has no exit and no rule left, so not even a signal opens its gate
    def "on #medium, a --decision '#reply' at a gate whose stage left the pipeline parks as the mismatch and is named as not recorded"() {
        given:
        atGate(medium)

        when:
        def end = m.resume(TASK, stageGone(), PLAIN, reply)

        then:
        reportOf(end) instanceof EscalationReport.PipelineMismatch
        new RunExitCodeMapper().getExitCode(end.stop) == 10
        !end.printed.contains('A reply may name')
        end.printed.contains(PauseContinuation.DECISION_NOT_RECORDED)
        history.after(parked).size() == 1
        history.decisionBodies(history.tip()) == []

        where:
        [medium, reply] << [
            MEDIA,
            [GO_ON, SEND_BACK, MISTYPED]
        ].combinations()
    }

    // Scenario: cli/manual-run / A mistyped signal at a gate is refused
    def "row 23: on #medium, a mistyped --decision at a gate whose pending signal lost its rule is a usage error, with nothing written and no promise that a plain text approves"() {
        given:
        atGate(medium)

        when:
        UsageException refused = null
        def warned = warnings {
            try {
                m.resume(TASK, pendingRuleGone(), PLAIN, MISTYPED)
            } catch (UsageException e) {
                refused = e
            }
        }

        then:
        refused.message.contains('Signal:plan-invalid')
        refused.message.contains('nothing was written')
        !refused.message.contains('to approve the checkpoint')
        warned.count { it.startsWith('[GF228]') } == 1
        history.tip() == parked

        where:
        medium << MEDIA
    }
}
