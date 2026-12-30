package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.tracker.HumanReply
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.fake.Replies
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.status.LoggingEventListener
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.time.Instant
import spock.lang.Specification

/**
 * A tracker reply that gives a signal, returned through {@link TakeDecisionResume} over mocked
 * mechanics (FR10, NFR-O1 of add-signal-transitions): the transition the decision commit took is one
 * operator line, and the run continues from the applied state after the acknowledge. The commit itself,
 * and a kill at the acknowledge, are driven over git by {@code TakeHumanSignalSpec}.
 */
class TakeDecisionResumeSignalSpec extends Specification implements RunChainFakes {

    ResumeMechanics<ResumeBootstrap> mechanics = Mock(ResumeMechanics)
    Tracker tracker = Mock(Tracker)

    // Scenario: pipeline/stage-transitions / A transition taken is logged once
    def "NFR-O1: a reply whose decision #what writes #lines.size() transition line(s), and the run continues at #target"() {
        given:
        def report = new EscalationReport.AttemptsExhausted(3)
        def parked = StartStates.at('build')
        def branch = LoadedBranchFixtures.host(LoadedBranchFixtures.documents(new RecordedOutcome.Escalated(report), report))
        def decision = new Decision('the reply', 'build', 'tracker', Instant.EPOCH, null, DecisionScope.TASK, null, Optional.ofNullable(signal))
        tracker.collectDecisions(REF) >> [
            new HumanReply('the reply', Instant.EPOCH)
        ]
        TaskState continued = null
        def steps = []

        when:
        def written = LogCaptureSupport.capture(LoggingEventListener, Level.DEBUG) {
            new TakeDecisionResume<ResumeBootstrap>(mechanics).resume(takeOrder(heldByUs(), tracker), branch, parked)
        }

        then:
        1 * mechanics.appendDecision(_, branch, parked, 'the reply', _) >> {
            steps << 'commit'
            branch.run(parked).handle(Replies.returned(decision, TransitionStoppedRenderSpec.LAW))
        }
        1 * tracker.acknowledgeDecision(*_) >> {
            steps << 'acknowledge'
        }
        1 * mechanics.resumeDecided(_, branch, _, _) >> { order, from, context, state ->
            continued = state
            steps << 'run'
            null
        }
        steps == [
            'commit',
            'acknowledge',
            'run'
        ]
        written*.formattedMessage == lines
        continued.position() == new Position.AtStage(target)

        where:
        what | signal || target | lines
        'gives a signal' | new Signal('rework') || 'plan' | [
            'transition taken: task=PROJ-1, stage=build, signal=rework, source=human, target=plan, visit=2'
        ]
        'gives none' | null || 'build' | []
    }
}
