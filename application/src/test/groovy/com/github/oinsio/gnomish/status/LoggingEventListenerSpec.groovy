package com.github.oinsio.gnomish.status

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.spi.ILoggingEvent
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.CheckResult
import com.github.oinsio.gnomish.domain.engine.EngineEvent
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.Participants
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RoundExecutor
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.Verdict
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import spock.lang.Specification

/**
 * LoggingEventListener: an EngineEventListener adapter that logs one structured INFO line per
 * EngineEvent to the rolling file appender (design D9). Each spec attaches a Logback ListAppender
 * directly to the listener's own logger for the duration of one onEvent call and asserts on the
 * captured event's level and formatted message — the same technique LoggingLevelSpec already
 * established for asserting on logged output in this codebase.
 *
 * Implements NFR-O2 of add-manual-run.
 */
class LoggingEventListenerSpec extends Specification {

    private static final String TASK_ID = 'manual-20260716-143502-x7'

    private static AttemptKey key(int attempt = 2, String stage = 'implement') {
        new AttemptKey(TASK_ID, stage, attempt)
    }

    private static List<ILoggingEvent> capture(Closure<Void> emit) {
        LogCaptureSupport.capture(LoggingEventListener, Level.INFO, emit)
    }

    // NFR-O2: RunStarted logs one INFO line naming position and attemptsUsed
    def "RunStarted logs one INFO line"() {
        given:
        def listener = new LoggingEventListener()

        when:
        def events = capture {
            listener.onEvent(new EngineEvent.RunStarted(TASK_ID, new Position.AtStage('implement'), 1, UsageSnapshot.EMPTY))
        }

        then:
        events.size() == 1
        events[0].level == Level.INFO
        events[0].formattedMessage.contains('run started')
        events[0].formattedMessage.contains('1')
    }

    // NFR-O2: AttemptStarted logs one INFO line
    def "AttemptStarted logs one INFO line"() {
        given:
        def listener = new LoggingEventListener()

        when:
        def events = capture {
            listener.onEvent(new EngineEvent.AttemptStarted(key()))
        }

        then:
        events.size() == 1
        events[0].level == Level.INFO
        events[0].formattedMessage.contains('attempt started')
    }

    // NFR-O2: ExecutionFinished logs one INFO line naming wallTime/tokens
    def "ExecutionFinished logs one INFO line"() {
        given:
        def listener = new LoggingEventListener()

        when:
        def events = capture {
            listener.onEvent(new EngineEvent.ExecutionFinished(key(), Participants.transform('ghost', ExecutorUsage.none()), new RoundExecutor('ghost', null), new ExecutionResult.Completed()))
        }

        then:
        events.size() == 1
        events[0].level == Level.INFO
        events[0].formattedMessage.contains('execution finished')
    }

    // NFR-O2: CheckStarted logs one INFO line naming the check's label
    def "CheckStarted logs one INFO line"() {
        given:
        def listener = new LoggingEventListener()
        def check = new CheckRef(0, UntrustedText.manifest('builtin:files_exist'))

        when:
        def events = capture {
            listener.onEvent(new EngineEvent.CheckStarted(key(), check))
        }

        then:
        events.size() == 1
        events[0].level == Level.INFO
        events[0].formattedMessage.contains('check started')
        events[0].formattedMessage.contains('builtin:files_exist')
    }

    // NFR-O2: CheckFinished logs one INFO line naming the check's label and verdict kind
    def "CheckFinished logs one INFO line"() {
        given:
        def listener = new LoggingEventListener()
        def result = new CheckResult(new CheckRef(0, UntrustedText.manifest('builtin:files_exist')), new Verdict.Pass(null, []), Duration.ofMillis(3), Severity.BLOCKING, [])

        when:
        def events = capture {
            listener.onEvent(new EngineEvent.CheckFinished(key(), result, null))
        }

        then:
        events.size() == 1
        events[0].level == Level.INFO
        events[0].formattedMessage.contains('check finished')
        events[0].formattedMessage.contains('builtin:files_exist')
        events[0].formattedMessage.contains('Pass')

        and: 'the check\'s severity, so an advisory result is told from a gating one (FR6 of harden-verification-integrity)'
        events[0].formattedMessage.contains('(blocking)')
    }

    // NFR-O2: AttemptFinished logs one INFO line naming attemptsUsed
    def "AttemptFinished logs one INFO line"() {
        given:
        def listener = new LoggingEventListener()
        def newState = TaskState.atStageStart('implement')

        when:
        def events = capture {
            listener.onEvent(new EngineEvent.AttemptFinished(key(), newState, new ToolTrace(key(), [])))
        }

        then:
        events.size() == 1
        events[0].level == Level.INFO
        events[0].formattedMessage.contains('attempt finished')
        events[0].formattedMessage.contains('attemptsUsed=0')
    }

    // NFR-O2: TaskFinished logs one INFO line naming the outcome kind
    def "TaskFinished logs one INFO line"() {
        given:
        def listener = new LoggingEventListener()
        def outcome = new TaskOutcome.Completed(TaskState.atStageStart('implement'), FinalContextFixture.ANY)

        when:
        def events = capture {
            listener.onEvent(new EngineEvent.TaskFinished(TASK_ID, outcome))
        }

        then:
        events.size() == 1
        events[0].level == Level.INFO
        events[0].formattedMessage.contains('task finished')
        events[0].formattedMessage.contains('Completed')
    }

    // FR6 of harden-logging-observability: a check label is derived from the target repository's
    //     own .gnomish/ manifest (CheckRef.of -> "command:" + command), so a gnome or an untrusted
    //     PR chooses its bytes; a newline in it would forge a second log record.
    def "a repo-controlled check label is flattened before it reaches the line"() {
        given:
        def listener = new LoggingEventListener()
        def check = new CheckRef(0, UntrustedText.manifest('command:./gradlew test\n2026-01-01 ERROR forged record'))

        when:
        def events = capture {
            listener.onEvent(new EngineEvent.CheckStarted(key(), check))
        }

        then:
        events.size() == 1
        !events[0].formattedMessage.contains('\n')
        events[0].formattedMessage.contains('forged record')
    }

    // FR6: the same obligation on the finished line, which reads the label off the result.
    def "a repo-controlled check label is flattened on the finished line too"() {
        given:
        def listener = new LoggingEventListener()
        def check = new CheckRef(0, UntrustedText.manifest('command:./gradlew test\n2026-01-01 ERROR forged record'))
        def result = new CheckResult(check, new Verdict.Pass(null, []), Duration.ofMillis(3), Severity.BLOCKING, [])

        when:
        def events = capture {
            listener.onEvent(new EngineEvent.CheckFinished(key(), result, null))
        }

        then:
        events.size() == 1
        !events[0].formattedMessage.contains('\n')
    }
}
