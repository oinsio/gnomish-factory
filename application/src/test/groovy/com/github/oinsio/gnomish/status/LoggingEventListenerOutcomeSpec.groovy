package com.github.oinsio.gnomish.status

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.spi.ILoggingEvent
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.EngineEvent
import com.github.oinsio.gnomish.domain.engine.EscalationKind
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.MismatchCause
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * The lines {@link LoggingEventListener} writes when something ends (FR3, FR8, FR9 of
 * fix-untruthful-operator-reports): the attempt line names the attempt that finished, its result
 * and where the task stands after it; the run's closing line names an escalation's kind in
 * {@link EscalationKind}'s word; a decision request adds one INFO line with the question, one line,
 * capped at {@link LoggingEventListener#REQUEST_EXCERPT_CHARS}.
 */
class LoggingEventListenerOutcomeSpec extends Specification {

    private static final String TASK_ID = 'T-9'

    private static List<ILoggingEvent> logged(EngineEvent event) {
        LogCaptureSupport.capture(LoggingEventListener, Level.DEBUG) {
            new LoggingEventListener().onEvent(event)
        }
    }

    private static EngineEvent.AttemptFinished finished(String stage, int attempt, AttemptRecord.Result result,
            Position after, int stageAttempts) {
        def record = AttemptRecords.of(attempt, result, Instant.EPOCH, [], ExecutorUsage.none(), [], Stop.none())
        def state = StartStates.inFirstVisit(after, stageAttempts, [record], UsageSnapshot.EMPTY, ExecutorVersions.none())
        def key = new AttemptKey(TASK_ID, stage, attempt)
        new EngineEvent.AttemptFinished(key, state, new ToolTrace(key, []))
    }

    private static EngineEvent.TaskFinished escalated(EscalationReport report) {
        new EngineEvent.TaskFinished(TASK_ID, new TaskOutcome.Escalated(
                        StartStates.at('implement'), FinalContextFixture.ANY, report))
    }

    // FR3: the second attempt of a stage passes and the task advances to the next stage
    // Scenario: observability/factory-logging / A pass names the stage it passed
    def "FR3: a pass names the stage it passed, its attempt and the next stage as the position"() {
        when:
        def events = logged(finished('implement', 1, AttemptRecord.Result.PASSED, new Position.AtStage('review'), 0))

        then:
        events.size() == 1
        events[0].level == Level.INFO
        events[0].formattedMessage ==
                'attempt finished: stage=implement, attempt=1, result=passed, position=review, stageAttempts=0'
    }

    // FR3: a quality failure stays at its stage and burns one of its attempts
    // Scenario: observability/factory-logging / A failure names the stage it stays at
    def "FR3: a failure names the stage, the attempt and the same stage as the position"() {
        when:
        def events = logged(finished('implement', 0, AttemptRecord.Result.QUALITY_FAILURE, new Position.AtStage('implement'), 1))

        then:
        events.size() == 1
        events[0].formattedMessage ==
                'attempt finished: stage=implement, attempt=0, result=qualityFailure, position=implement, stageAttempts=1'
    }

    // FR3: each result in the status document's word, each position in its own words
    def "FR3: a round ending #result at #after reads result=#word, position=#where"() {
        when:
        def message = logged(finished('implement', 2, result, after, 2))[0].formattedMessage

        then:
        message.contains(", result=${word}, position=${where}, stageAttempts=2")

        where:
        result | after || word | where
        AttemptRecord.Result.CANNOT_VERIFY | new Position.AtStage('implement') || 'cannotVerify' | 'implement'
        AttemptRecord.Result.DECISION_NEEDED | new Position.AtStage('implement') || 'decisionNeeded' | 'implement'
        AttemptRecord.Result.BUDGET_EXHAUSTED | new Position.AtStage('implement') || 'budgetExhausted' | 'implement'
        AttemptRecord.Result.PASSED | new Position.AwaitingApproval('implement') || 'passed' | 'awaitingApproval(implement)'
        AttemptRecord.Result.PASSED | new Position.PipelineEnd() || 'passed' | 'pipelineEnd'
    }

    // FR3, D15: the attempt line takes the result's word from its owner, over the whole constant set
    def "FR3: the attempt line writes #result as its owner's word"() {
        expect:
        logged(finished('implement', 0, result, new Position.AtStage('implement'), 1))[0].formattedMessage
                .contains(", result=${result.wire()}, ")

        where:
        result << AttemptRecord.Result.values()
    }

    // NFR-S1: a stage name is the pipeline's own text; a line break in it cannot forge a record
    def "NFR-S1: a stage name with a line break stays on the attempt line's one line"() {
        when:
        def message = logged(finished('build\nERROR forged', 0, AttemptRecord.Result.PASSED,
                new Position.AwaitingApproval('build\nERROR forged'), 0))[0].formattedMessage

        then:
        !message.contains('\n')
        message.contains('forged')
    }

    // FR8: a run that did not escalate names its outcome and no kind
    def "FR8: a completed run's closing line names its outcome and no kind"() {
        when:
        def events = logged(new EngineEvent.TaskFinished(TASK_ID,
                new TaskOutcome.Completed(StartStates.at('implement'), FinalContextFixture.ANY)))

        then:
        events.size() == 1
        events[0].level == Level.INFO
        events[0].formattedMessage == 'task finished: outcome=Completed'
    }

    // FR8: an escalated run's closing line names the kind in EscalationKind's word
    def "FR8: an escalation of kind #word is named on the closing line"() {
        when:
        def events = logged(escalated(report))

        then:
        events[0].level == Level.INFO
        events[0].formattedMessage == "task finished: outcome=Escalated, kind=${word}"
        word == EscalationKind.word(report)

        and: 'only a decision request adds the question line'
        events.size() == (report instanceof EscalationReport.DecisionNeeded ? 2 : 1)

        where:
        report || word
        new EscalationReport.AttemptsExhausted(3) || 'attemptsExhausted'
        new EscalationReport.DecisionNeeded(UntrustedText.agent('Q?'), ConsultOptions.ofGnome([])) || 'decisionNeeded'
        new EscalationReport.CannotVerify(new CheckRef(0, UntrustedText.manifest('external:ci')),
                UntrustedText.subprocess('down'), UntrustedText.subprocess('')) || 'cannotVerify'
        new EscalationReport.PipelineMismatch(new MismatchCause.StaleStage(UntrustedText.branchDocument('legacy'))) || 'pipelineMismatch'
        new EscalationReport.CannotExecute(UntrustedText.subprocess('boom'), []) || 'cannotExecute'
        new EscalationReport.BudgetExhausted(UntrustedText.agent('tokens 1000')) || 'budgetExhausted'
    }

    // FR9: the gnome's question reaches the log, one INFO line under the task, cut at 512 characters
    // Scenario: observability/factory-logging / The question is in the log
    def "FR9: a decision request logs one INFO line with the task and the question, capped"() {
        given:
        def question = UntrustedText.agent('Keep the legacy API? ' + 'x' * 2000)

        when:
        def events = logged(escalated(new EscalationReport.DecisionNeeded(question, ConsultOptions.ofGnome([]))))

        then:
        events.size() == 2
        events[1].level == Level.INFO
        events[1].formattedMessage == "decision requested: task=${TASK_ID}, question=" +
                question.excerpt(LoggingEventListener.REQUEST_EXCERPT_CHARS)
        LoggingEventListener.REQUEST_EXCERPT_CHARS == 512
        question.excerpt(512).length() <= 512
    }

    // FR9, NFR-S1: a question with line breaks and control sequences stays one neutralized record
    // Scenario: observability/factory-logging / A hostile question stays one line
    def "FR9: a hostile question stays one line with its controls neutralized"() {
        when:
        def events = logged(escalated(new EscalationReport.DecisionNeeded(
                        UntrustedText.agent('Ship it?\n2026-01-01 ERROR forged\u001b[31m red'), ConsultOptions.ofGnome([]))))

        then:
        events.size() == 2
        String line = events[1].formattedMessage
        !line.contains('\n')
        !line.contains('\u001b')
        line.contains('forged')
    }
}
