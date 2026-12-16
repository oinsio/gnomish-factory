package com.github.oinsio.gnomish.status

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.spi.ILoggingEvent
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.CheckResult
import com.github.oinsio.gnomish.domain.engine.EngineEvent
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ModelUsage
import com.github.oinsio.gnomish.domain.engine.Participants
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RoundExecutor
import com.github.oinsio.gnomish.domain.engine.TokenUsage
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

    // NFR-O2 of add-manual-run; D1, D13 clause 2 of fix-untruthful-operator-reports: the run-start
    //     line names its counter by the stage's scope and renders the position as the attempt line does
    def "RunStarted logs one INFO line naming the position and stageAttempts: #position"() {
        given:
        def listener = new LoggingEventListener()

        when:
        def events = capture {
            listener.onEvent(new EngineEvent.RunStarted(TASK_ID, position, 1, UsageSnapshot.EMPTY))
        }

        then:
        events.size() == 1
        events[0].level == Level.INFO
        events[0].formattedMessage == "run started: position=${rendered}, stageAttempts=1"

        where:
        position || rendered
        new Position.AtStage('implement') || 'implement'
        new Position.AwaitingApproval('implement') || 'awaitingApproval(implement)'
        new Position.PipelineEnd() || 'pipelineEnd'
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

    // FR13, D9 as amended again of fix-untruthful-operator-reports: the execution's line names its
    //     usage per model in UsageText's words, never a record's own toString
    def "ExecutionFinished names its usage in the one text form: #name"() {
        when:
        def usage = Participants.transform('ghost', new ExecutorUsage(null, [], byModel))
        def events = capture {
            new LoggingEventListener().onEvent(new EngineEvent.ExecutionFinished(key(), usage, new RoundExecutor('ghost', null), new ExecutionResult.Completed()))
        }

        then:
        events.size() == 1
        events[0].formattedMessage.endsWith(", usage=${rendered}")
        !events[0].formattedMessage.contains('ModelUsage[')
        !events[0].formattedMessage.contains('TokenUsage[')

        where:
        name | byModel || rendered
        'priced' | ['alpha-model': new ModelUsage(new TokenUsage(1, 2, 3, 4), new BigDecimal('0.0123'))] || '{alpha-model=1/2/3/4 $0.0123}'
        'unpriced' | ['zeta-model': new ModelUsage(new TokenUsage(5, 6, 7, 8), null)] || '{zeta-model=5/6/7/8 unpriced}'
        'empty' | [:] || 'unreported'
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

    // The attempt line and the run's closing line: LoggingEventListenerOutcomeSpec.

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
