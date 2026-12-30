package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.console.DialogConsole
import com.github.oinsio.gnomish.app.port.console.fake.ScriptedConsoleIO
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.EntryReason
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.status.LoggingEventListener
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import spock.lang.Specification

/**
 * The {@code run} path's {@code --decision} gives a signal as the tracker's reply does (design D7, D9
 * of add-signal-transitions): {@link EscalationResume} hands the builder the task's pipeline, the
 * applied run moves to the rule's target, and the transition is one operator line, written when the
 * decision commit landed.
 *
 * <p>Implements FR10, NFR-S2, NFR-O1 of add-signal-transitions (task 7.3).
 */
class EscalationResumeSignalSpec extends Specification {

    private static final Instant NOW = Instant.parse('2026-12-27T10:00:00Z')
    private static final EscalationReport QUESTION = new EscalationReport.DecisionNeeded(
    UntrustedText.agent('which?'), ConsultOptions.ofGnome([UntrustedText.agent('a')]))
    private static final TaskOutcome.Escalated ASKED = new TaskOutcome.Escalated(StartStates.at('build'),
    new TaskContext('manual-3', UntrustedText.tracker('title'), UntrustedText.tracker('body'), []), QUESTION)

    private EscalationResume resume = new EscalationResume(new DialogConsole(new ScriptedConsoleIO()),
    Clock.fixed(NOW, ZoneOffset.UTC), new TerminalOutcomeRender.ReturnPath(Path.of('/work/clone'), 'manual-3'))

    private RunnerOutcomeLoop.Resumption resumed(String decision) {
        resume.resume(RunRepositoryDouble.escalated(ASKED), ASKED, decision, TransitionStoppedRenderSpec.LAW)
    }

    // Scenario: pipeline/stage-transitions / A reply with a signal line moves a parked task
    // Scenario: pipeline/stage-transitions / A transition taken is logged once
    def "FR10, NFR-O1: a --decision opening with a signal line answers the question, moves the task and is one transition line"() {
        given:
        RunnerOutcomeLoop.Resumption resumption = null

        when:
        def lines = LogCaptureSupport.capture(LoggingEventListener, Level.DEBUG) {
            resumption = resumed('Signal: rework\nThe plan is wrong.')
        }

        then:
        resumption.state().position() == new Position.AtStage('plan')
        resumption.state().visit().opening() == VisitOpening.SIGNALLED
        resumption.state().visit().reason() == Optional.of(new EntryReason(new RuleRef('build', new Signal('rework')), SignalSource.HUMAN))
        resumption.context().decisions()*.body() == [
            'Signal: rework\nThe plan is wrong.'
        ]
        resumption.context().decisions()[0].signal() == Optional.of(new Signal('rework'))

        and:
        lines*.formattedMessage == [
            'transition taken: task=manual-3, stage=build, signal=rework, source=human, target=plan, visit=2'
        ]
    }

    // Scenario: pipeline/stage-transitions / A mistyped signal at a park is an ordinary decision
    // Scenario: pipeline/stage-transitions / A signal the law does not give to a human is not followed
    def "FR10, NFR-S2: a --decision opening with '#line' stays at the stage as an ordinary decision, with one WARN and no transition line"() {
        given:
        RunnerOutcomeLoop.Resumption resumption = null
        def warnings = []

        when:
        def lines = LogCaptureSupport.capture(LoggingEventListener, Level.DEBUG) {
            warnings = LogCaptureSupport.capture(ResumeDecisionCommit, Level.WARN) {
                resumption = resumed(line)
            }
        }

        then:
        resumption.state().position() == new Position.AtStage('build')
        resumption.state().visit().opening() == VisitOpening.DECIDED
        resumption.context().decisions()*.body() == [line]
        resumption.context().decisions()[0].signal() == Optional.empty()
        lines.isEmpty()
        warnings.size() == 1
        warnings[0].formattedMessage.startsWith(OperatorEvent.SIGNAL_LINE_UNHONOURED.head())
        warnings[0].argumentArray.toList().take(2) == ['manual-3', line]

        where:
        line << [
            'signal:rework',
            'Signal: replan'
        ]
    }

    // Scenario: pipeline/stage-transitions / A transition taken is logged once
    def "NFR-O1: a bare return and an ordinary decision write no transition line"() {
        expect:
        LogCaptureSupport.capture(LoggingEventListener, Level.DEBUG) {
            resume.resume(RunRepositoryDouble.escalated(exhausted), exhausted, decision, TransitionStoppedRenderSpec.LAW)
        }.isEmpty()

        where:
        decision << [null, 'go on']
        exhausted = new TaskOutcome.Escalated(StartStates.at('build'), ASKED.finalContext(), new EscalationReport.AttemptsExhausted(3))
    }
}
