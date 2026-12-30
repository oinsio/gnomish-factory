package com.github.oinsio.gnomish.app

import static com.github.oinsio.gnomish.app.HumanSignals.REPLY
import static com.github.oinsio.gnomish.app.HumanSignals.law
import static com.github.oinsio.gnomish.app.HumanSignals.line
import static com.github.oinsio.gnomish.app.HumanSignals.moved
import static com.github.oinsio.gnomish.app.HumanSignals.transitionLines

import com.github.oinsio.gnomish.domain.engine.EntryReason
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TransitionCounts
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * {@code gnomish run --resume --decision} whose text opens with a signal line (FR10, design D7, D9 of
 * add-signal-transitions), on both lifecycle media over a bare origin: a task parked by a real run is
 * answered, one decision commit moves it, and the resume continues at the rule's target.
 *
 * <p>A scripted box closes no round, so a container round that opened ends as an abort of its stage,
 * where the host's ends at the stage's own park ({@link MismatchResumes#stageRun}).
 */
class RunHumanSignalSpec extends Specification implements MismatchResumes {

    private static final String TASK = 'SIGNAL-1'
    private static final List<String> MEDIA = ['host', 'container']

    @TempDir
    Path tempDir

    // Scenario: pipeline/stage-transitions / A reply with a signal line moves a parked task
    // Scenario: pipeline/stage-transitions / A transition taken is logged once
    def "FR10: on #medium, a --decision opening with a signal line answers the question in one commit that moves the task, and the run continues at the target"() {
        given: 'a task whose gnome asked at implement'
        def m = mediumOf(medium)
        m.park(TASK, law(), 'decision-needed')
        def history = new BranchHistory(m.origin(), TASK)
        def parked = history.tip()
        assert parkedReport(history) instanceof EscalationReport.DecisionNeeded

        when:
        ResumeEnd end = null
        def lines = transitionLines {
            end = m.resume(TASK, law(), 'plain-round', REPLY)
        }
        def decided = history.after(parked).first()

        then: 'the one decision commit carries the reply, the cleared park and the transition'
        history.outcome(decided) == null
        history.decisionBodies(decided) == [REPLY]
        history.record(decided).context().decisions()[0].signal() == Optional.of(new Signal('plan-invalid'))
        history.record(decided).context().decisions()[0].answers() != null
        moved(history.state(parked), history.state(decided))

        and: 'the round after it is the target stage\'s, no later commit records a second decision'
        stageRun(end) == 'revise-plan'
        history.after(decided).every {
            history.decisionBodies(it) == [REPLY]
        }

        and:
        lines == [
            line(TASK, history.state(decided).visit().number())
        ]

        where:
        medium << MEDIA
    }

    // Scenario: pipeline/stage-transitions / A mistyped signal at a park is an ordinary decision
    // Scenario: pipeline/stage-transitions / A signal the law does not give to a human is not followed
    def "FR10, NFR-S2: on #medium, a --decision opening with '#opening' is an ordinary decision that moves nothing"() {
        given:
        def m = mediumOf(medium)
        m.park(TASK, law(), 'decision-needed')
        def history = new BranchHistory(m.origin(), TASK)
        def parked = history.tip()

        when:
        def lines = transitionLines {
            m.resume(TASK, law(), 'decision-needed', opening)
        }
        def decided = history.after(parked).first()

        then:
        history.outcome(decided) == null
        history.decisionBodies(decided) == [opening]
        history.record(decided).context().decisions()[0].signal() == Optional.empty()
        history.position(decided) == new Position.AtStage('implement')
        history.state(decided).visit().opening() == VisitOpening.DECIDED
        lines.isEmpty()

        where:
        [medium, opening] << [
            MEDIA,
            [
                'signal:plan-invalid',
                'Signal: replan'
            ]
        ].combinations()
    }

    // NFR-R1, design D9: the decision commit is the whole transition, so the pickup only continues it
    // Scenario: pipeline/stage-transitions / A recovered transition is not logged again
    // Scenario: pipeline/stage-transitions / A second recovery pass changes nothing
    def "NFR-R1: on #medium, a resume killed after the decision commit is continued at the target by the next one, which records no second decision"() {
        given:
        def m = mediumOf(medium)
        m.park(TASK, law(), 'decision-needed')
        def history = new BranchHistory(m.origin(), TASK)
        def parked = history.tip()

        when:
        m.resumeKilledAt(ResumeKill.AFTER_RETURN, TASK, law(), 'plain-round', REPLY)

        then:
        thrown(RunKills.SimulatedKill)
        history.after(parked).size() == 1
        def killed = history.tip()
        moved(history.state(parked), history.state(killed))

        when: 'two resumes die as the round of the target opens, and a third lives'
        ResumeEnd end = null
        def lines = transitionLines {
            assert resumedTwiceToTheRound(m, history, TASK, law()) == 'revise-plan'
            end = m.resume(TASK, law(), 'plain-round', null)
        }

        then:
        stageRun(end) == 'revise-plan'
        history.state(history.tip()).transitions() == history.state(killed).transitions()
        history.after(killed).every {
            history.decisionBodies(it) == [REPLY]
        }
        lines.isEmpty()

        where:
        medium << MEDIA
    }

    // D25: a mismatch at a stage asks no question, so a reply with a signal is followed by the current law
    def "FR10, FR15: on #medium, a pipeline mismatch at a stage answered by a signal line moves by the rule the law holds now"() {
        given: 'a visit whose own rule is gone, parked as a mismatch'
        def m = mediumOf(medium)
        def visit = new StageVisit(2, VisitOpening.SIGNALLED,
                Optional.of(new EntryReason(new RuleRef('implement', new Signal('gone')), SignalSource.STAGE)))
        m.record(TASK, new TaskState(new Position.AtStage('implement'), visit, 0, [], UsageSnapshot.EMPTY,
        ExecutorVersions.none(), [], 0, TransitionCounts.recorded([visit], 1), Optional.empty(), Optional.empty()))
        m.resume(TASK, law(), 'plain-round', null)
        def history = new BranchHistory(m.origin(), TASK)
        def parked = history.tip()
        assert parkedReport(history) instanceof EscalationReport.PipelineMismatch

        when:
        def end = m.resume(TASK, law(), 'plain-round', REPLY)

        then: 'the new visit rests on a rule the law holds, so no mismatch is raised again'
        moved(history.state(parked), history.state(history.after(parked).first()))
        stageRun(end) == 'revise-plan'

        where:
        medium << MEDIA
    }
}
