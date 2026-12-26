package com.github.oinsio.gnomish.status

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.CheckResult
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.EngineEvent
import com.github.oinsio.gnomish.domain.engine.EntryReason
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.Participants
import com.github.oinsio.gnomish.domain.engine.PendingSubject
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.PositionChoice
import com.github.oinsio.gnomish.domain.engine.RecordedConsult
import com.github.oinsio.gnomish.domain.engine.RoundExecutor
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TokenUsage
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.Verdict
import com.github.oinsio.gnomish.domain.engine.fake.Snapshots
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.Unpriced
import com.github.oinsio.gnomish.domain.engine.port.PendingTurn
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import java.time.Instant
import spock.lang.Specification

/**
 * FR3 of harden-logging-observability, manual-run delta scenario "Manual run ends with the
 * summary": a manual run has no terminal {@code TakeResult} to map, so its summary is assembled
 * from the engine's own run bookends — and it must come out in the identical form the serve/take
 * end produces, for every terminal outcome a manual run can reach.
 */
class SummaryAccumulatorListenerSpec extends Specification {

    private static final String TASK_ID = 'manual-20260716-143502-x7'

    private LogCaptureSupport capture

    def setup() {
        capture = LogCaptureSupport.attach(AnchorLog)
    }

    def cleanup() {
        capture.detach()
    }

    private static TaskState state(int attemptsUsed = 2, Position position = new Position.AtStage('implement')) {
        StartStates.inFirstVisit(position, attemptsUsed, [], Snapshots.executed(['sonnet': new TokenUsage(11, 22, 33, 44)]), ExecutorVersions.none())
    }

    private static void run(SummaryAccumulatorListener listener, TaskOutcome outcome) {
        listener.onEvent(new EngineEvent.RunStarted(TASK_ID, new Position.AtStage('implement'), 0, UsageSnapshot.EMPTY))
        listener.onEvent(new EngineEvent.TaskFinished(TASK_ID, outcome))
    }

    // FR3: every terminal outcome a manual run can reach produces exactly one summary, at the
    // level that outcome warrants, in the shared form.
    // Scenario: cli/manual-run / Manual run ends with the summary
    // Scenario: cli/manual-run / The summary uses the shared renderer
    // Scenario: observability/factory-logging / Manual run gets the same summary
    def "a manual run ends with one summary line for a #outcome terminal"() {
        given:
        def listener = new SummaryAccumulatorListener(new PickupHolder())

        when:
        run(listener, outcome)

        then:
        capture.list.size() == 1
        capture.list[0].level == level

        and:
        String message = capture.list[0].formattedMessage
        message.contains("task summary: outcome=${word}")
        message.contains('stage=implement')
        message.contains('stageAttempts=2')
        message.contains('tokens={sonnet=11/22/33/44}')

        where:
        outcome | word | level
        new TaskOutcome.Completed(state(), FinalContextFixture.ANY) | 'delivered' | Level.INFO
        new TaskOutcome.Paused(state(), FinalContextFixture.ANY, 'implement') | 'awaitingHuman' | Level.INFO
        new TaskOutcome.Escalated(state(), FinalContextFixture.ANY, new EscalationReport.AttemptsExhausted(3)) | 'awaitingHuman' | Level.INFO
        new TaskOutcome.Aborted(state(), FinalContextFixture.ANY, new AttemptKey(TASK_ID, 'implement', 2), UntrustedText.subprocess('push failed')) | 'aborted' | Level.WARN
    }

    // FR3: the wall time is the elapsed run — the difference between the two bookends, never a raw
    // monotonic reading. A summary reporting the clock's own origin instead would hand the operator
    // a duration that looks like a fact and is off by however long the machine has been up.
    def "the wall time is the run's own elapsed time, not a raw monotonic reading"() {
        given:
        def listener = new SummaryAccumulatorListener(new PickupHolder())

        when:
        run(listener, new TaskOutcome.Completed(state(), FinalContextFixture.ANY))

        then:
        def matcher = capture.list[0].formattedMessage =~ /wall=([^,]+)/
        matcher.find()
        // a non-negative time under a minute reads as whole seconds alone (UX1)
        matcher.group(1) ==~ /\d+ s/
    }

    // FR3, design D8: the two parks are distinguished by the same reason names the serve/take end
    // reads off the tracker port, so an identical situation reads identically in either mode.
    def "the two park families name their reason the way the tracker port does"() {
        given:
        def listener = new SummaryAccumulatorListener(new PickupHolder())

        when:
        run(listener, new TaskOutcome.Paused(state(), FinalContextFixture.ANY, 'implement'))
        run(listener, new TaskOutcome.Escalated(state(), FinalContextFixture.ANY, new EscalationReport.AttemptsExhausted(3)))

        then:
        capture.list[0].formattedMessage.contains('(CHECKPOINT)')
        capture.list[1].formattedMessage.contains('(ESCALATION: attemptsExhausted)')
    }

    // FR3: a run that finished the pipeline names the position rather than rendering a bare null.
    def "a completed pipeline renders its position as pipelineEnd"() {
        given:
        def listener = new SummaryAccumulatorListener(new PickupHolder())

        when:
        run(listener, new TaskOutcome.Completed(state(1, new Position.PipelineEnd()), FinalContextFixture.ANY))

        then:
        capture.list[0].formattedMessage.contains('stage=pipelineEnd')
    }

    // FR1 of make-checkpoint-gate-durable: a checkpoint holds the task at the gate, so the summary
    //     names the stage that passed — not the next stage, not a bare end of pipeline.
    def "a checkpoint at a gate renders the stage that passed"() {
        given:
        def listener = new SummaryAccumulatorListener(new PickupHolder())

        when:
        run(listener, new TaskOutcome.Paused(state(0, new Position.AwaitingApproval('release')), FinalContextFixture.ANY, 'release'))

        then:
        capture.list[0].formattedMessage.contains('stage=release')
    }

    // The listener's other ten events are not its business: a run that emitted attempts and
    // checks along the way still ends with exactly one line, not one per event.
    def "no event other than the run bookends produces a line"() {
        given:
        def listener = new SummaryAccumulatorListener(new PickupHolder())
        def key = new AttemptKey(TASK_ID, 'implement', 1)

        when:
        listener.onEvent(new EngineEvent.RunStarted(TASK_ID, new Position.AtStage('implement'), 0, UsageSnapshot.EMPTY))
        listener.onEvent(new EngineEvent.AttemptStarted(key))
        listener.onEvent(new EngineEvent.CheckStarted(key, new CheckRef(0, UntrustedText.manifest('files_exist'))))
        listener.onEvent(new EngineEvent.PendingPolled(key, new PendingSubject.Check(new CheckRef(0, UntrustedText.manifest('files_exist'))),
                'scm-status', UntrustedText.subprocess('k-1'), PendingTurn.Origin.ISSUED, Duration.ofSeconds(30),
                Duration.ofMinutes(9)))
        listener.onEvent(new EngineEvent.PendingTimedOut(key, new PendingSubject.Check(new CheckRef(0, UntrustedText.manifest('files_exist'))),
                'scm-status', UntrustedText.subprocess('k-1'), Duration.ofMinutes(10), new ExecutionResult.Failed(
                        ExecutionResult.FailureClass.QUALITY, UntrustedText.factory('timed out'), [], null)))
        listener.onEvent(new EngineEvent.CheckFinished(key,
                new CheckResult(new CheckRef(0, UntrustedText.manifest('files_exist')), new Verdict.Pass(null, []), Duration.ZERO, Severity.BLOCKING, []), null))
        listener.onEvent(new EngineEvent.ExecutionFinished(key, Participants.transform('ghost', ExecutorUsage.none()), new RoundExecutor('ghost', null), new ExecutionResult.Completed()))
        listener.onEvent(new EngineEvent.AttemptFinished(key, state(), new ToolTrace(key, [])))
        listener.onEvent(new EngineEvent.ArbiterConsulted(key, new RecordedConsult('claude', DecisionScope.TASK, Instant.EPOCH,
                new RecordedConsult.CannotDecide(UntrustedText.agent('no rule')), []), UntrustedText.agent('Keep it?')))
        listener.onEvent(new EngineEvent.TransitionTaken(TASK_ID, new EntryReason(new RuleRef('review', new Signal('again')), SignalSource.STAGE),
                'implement', 2))
        listener.onEvent(new EngineEvent.TransitionRefused(TASK_ID, new PositionChoice.Refused(new RuleRef('review', new Signal('again')),
                PositionChoice.Limit.RULE, 5), SignalSource.STAGE))
        listener.onEvent(new EngineEvent.TaskFinished(TASK_ID, new TaskOutcome.Completed(state(), FinalContextFixture.ANY)))

        then:
        capture.list.size() == 1
    }
}
