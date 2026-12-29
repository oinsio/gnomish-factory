package com.github.oinsio.gnomish.app

import static com.github.oinsio.gnomish.app.GateReplies.GO_ON
import static com.github.oinsio.gnomish.app.GateReplies.MISTYPED
import static com.github.oinsio.gnomish.app.GateReplies.SEND_BACK
import static com.github.oinsio.gnomish.app.GateReplies.approved
import static com.github.oinsio.gnomish.app.GateReplies.law
import static com.github.oinsio.gnomish.app.GateReplies.sentBack
import static com.github.oinsio.gnomish.app.GateReplies.warnings
import static com.github.oinsio.gnomish.app.HumanSignals.transitionLines

import com.github.oinsio.gnomish.adapter.git.state.TaskOutcomeDto
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.Position
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * {@code gnomish run --resume --decision} of a task at a gate (rows 21, 22 and 23 of
 * add-signal-transitions' state table; FR10, FR11, design D9, D12), on both lifecycle media over a bare
 * origin: a real run parks at the gate of {@code build}, and the operator's text approves it, sends the
 * task elsewhere, or is refused with nothing written.
 *
 * <p>Implements FR10, FR11, NFR-R1, NFR-S2 of add-signal-transitions (task 7.5).
 */
class RunGateReplySpec extends Specification implements MismatchResumes {

    private static final String TASK = 'GATE-REPLY-1'
    private static final List<String> MEDIA = ['host', 'container']
    private static final String PLAIN = 'plain-round'
    private static final String SIGNALLED = GateSignals.SCENARIO

    @TempDir
    Path tempDir

    ContinuationMedium m
    BranchHistory history
    String parked

    /** A real run parked at the gate of {@code build}, whose round gave the pending signal in {@code SIGNALLED}. */
    private void atGate(String medium, String scenario) {
        m = mediumOf(medium)
        m.park(TASK, law(), scenario)
        history = new BranchHistory(m.origin(), TASK)
        parked = history.tip()
        assert history.outcome(parked) instanceof TaskOutcomeDto.Paused
        assert history.position(parked) == new Position.AwaitingApproval('build')
    }

    // Scenario: cli/manual-run / A decision at a gate is read
    // Scenario: pipeline/stage-transitions / A reply at a gate without a signal line is recorded and approves
    def "row 21: on #medium, a --decision with no signal line approves the gate in the one commit that records it, to the exit"() {
        given:
        atGate(medium, 'signalless-round')

        when:
        def lines = transitionLines { m.resume(TASK, law(), PLAIN, GO_ON) }
        def commits = history.after(parked)

        then: 'one commit clears the park, records the reply and leaves the gate'
        history.outcome(commits.first()) == null
        history.decisionBodies(commits.first()) == [GO_ON]
        history.record(commits.first()).context().decisions()[0].author() == 'operator'
        history.record(commits.first()).context().decisions()[0].stage() == 'build'
        approved(history.state(parked), history.state(commits.first()))

        and: 'no later commit records a second decision, and no transition by a signal was announced'
        commits.every { history.decisionBodies(it) == [GO_ON] }
        lines.isEmpty()

        where:
        medium << MEDIA
    }

    // Scenario: pipeline/stage-transitions / A reply at a gate without a signal line is recorded and approves
    // Scenario: pipeline/stage-transitions / A transition taken is logged once
    def "row 21: on #medium, a --decision with no signal line at a gate that holds a signal is recorded and lets that signal move the task"() {
        given:
        atGate(medium, SIGNALLED)

        when:
        ResumeEnd end = null
        def lines = transitionLines {
            end = m.resume(TASK, law(), PLAIN, GO_ON)
        }
        def approval = history.after(parked).first()

        then:
        history.decisionBodies(approval) == [GO_ON]
        GateSignals.followed(history.state(parked), history.state(approval))
        stageRun(end) == 'revise'

        and: 'the stage gave the signal; the reply only let it take effect'
        lines == [
            GateSignals.line(TASK, history.state(approval).visit().number())
        ]

        where:
        medium << MEDIA
    }

    // Scenario: cli/manual-run / A decision at a gate is read
    // Scenario: pipeline/stage-transitions / A reply at a gate with a signal line routes the task
    def "row 22: on #medium, a --decision with a signal a human may give wins over the pending one"() {
        given:
        atGate(medium, SIGNALLED)

        when:
        ResumeEnd end = null
        def lines = transitionLines {
            end = m.resume(TASK, law(), PLAIN, SEND_BACK)
        }
        def decided = history.after(parked).first()

        then:
        history.decisionBodies(decided) == [SEND_BACK]
        history.outcome(decided) == null
        sentBack(history.state(parked), history.state(decided))
        stageRun(end) == 'rethink'
        lines == [
            GateReplies.line(TASK, history.state(decided).visit().number())
        ]

        where:
        medium << MEDIA
    }

    // Scenario: cli/manual-run / A mistyped signal at a gate is refused
    // Scenario: pipeline/stage-transitions / A mistyped signal at a gate approves nothing
    def "row 23: on #medium, a --decision opening with '#line' is a usage error that names the line, with one warning and nothing written"() {
        given:
        atGate(medium, SIGNALLED)

        when:
        UsageException refused = null
        def warned = warnings {
            try {
                m.resume(TASK, law(), PLAIN, line + '\nPlan again.')
            } catch (UsageException e) {
                refused = e
            }
        }

        then: 'the operator reads the line, and what became of it'
        refused.message.contains(line)
        refused.message.contains('nothing was written')

        and: 'one warning names it, and does not claim it was recorded'
        warned.size() == 1
        warned[0].contains(line)
        warned[0].contains(TASK)
        warned[0].contains('nothing was written')

        and:
        history.tip() == parked

        where:
        [medium, line] << [
            MEDIA,
            [
                'Signal:plan-invalid',
                'Signal: needs-revision'
            ]
        ].combinations()
    }

    // The gate of a run that died before its park was recorded, and the gate under an escalation an earlier
    // resume recorded: a reply is read by the position, whatever the outcome says
    def "row 21: on #medium, a --decision approves a gate whose tip records #what"() {
        given:
        m = mediumOf(medium)
        history = new BranchHistory(m.origin(), TASK)
        prepare(m)
        parked = history.tip()

        expect:
        history.position(parked) == new Position.AwaitingApproval('build')
        recorded(history, parked)

        when:
        m.resume(TASK, law(), PLAIN, GO_ON)
        def approval = history.after(parked).first()

        then: 'the reply answers no escalation: the decision names no question'
        history.decisionBodies(approval) == [GO_ON]
        history.record(approval).context().decisions()[0].answers() == null
        history.outcome(approval) == null
        GateSignals.followed(history.state(parked), history.state(approval))

        where:
        [
            medium,
            what,
            prepare,
            recorded
        ] << [
            MEDIA,
            [
                [
                    'no outcome',
                    { ContinuationMedium it ->
                        it.parkKilled(TASK, law(), SIGNALLED)
                    },
                    { BranchHistory h, String tip ->
                        h.outcome(tip) == null
                    }
                ],
                [
                    'an earlier mismatch',
                    { ContinuationMedium it ->
                        it.park(TASK, law(), SIGNALLED)
                        it.resume(TASK, ParkPipelines.pausing('build', 'deploy'), PLAIN, null)
                    },
                    { BranchHistory h, String tip ->
                        h.record(tip).lastEscalation() instanceof EscalationReport.PipelineMismatch
                    }
                ]
            ]
        ].combinations().collect { [it[0]] + it[1] }
    }

    // NFR-R1: the approval commit is the whole act, so the pickup records nothing again
    def "NFR-R1: on #medium, a resume killed after the approval commit with its reply is continued by the next one, which records no second decision"() {
        given:
        atGate(medium, SIGNALLED)

        when:
        m.resumeKilledAt(ResumeKill.AFTER_RETURN, TASK, law(), PLAIN, GO_ON)

        then:
        thrown(RunKills.SimulatedKill)
        history.after(parked).size() == 1
        def killed = history.tip()
        history.decisionBodies(killed) == [GO_ON]

        when:
        ResumeEnd end = null
        def lines = transitionLines {
            end = m.resume(TASK, law(), PLAIN, null)
        }

        then:
        stageRun(end) == 'revise'
        history.after(killed).every { history.decisionBodies(it) == [GO_ON] }
        history.state(history.tip()).transitions() == history.state(killed).transitions()
        lines.isEmpty()

        where:
        medium << MEDIA
    }
}
