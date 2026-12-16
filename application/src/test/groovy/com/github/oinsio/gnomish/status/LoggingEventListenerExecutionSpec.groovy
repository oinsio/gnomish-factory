package com.github.oinsio.gnomish.status

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.EngineEvent
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.Participants
import com.github.oinsio.gnomish.domain.engine.RoundExecutor
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.time.Duration
import spock.lang.Specification

/**
 * The execution's line of {@link LoggingEventListener} (FR13, D9 as amended again of
 * fix-untruthful-operator-reports): an absent field reads as the dash, the executor's wall time
 * included, never as {@code null}.
 */
class LoggingEventListenerExecutionSpec extends Specification {

    // FR13, D9 as amended again of fix-untruthful-operator-reports: an unreported wall time reads
    //     wallTime=-, a reported one its duration
    def "ExecutionFinished names the wall time, or the dash when none was reported: #name"() {
        when:
        def usage = Participants.transform('ghost', new ExecutorUsage(wallTime, [], [:]))
        def events = LogCaptureSupport.capture(LoggingEventListener, Level.INFO) {
            new LoggingEventListener().onEvent(new EngineEvent.ExecutionFinished(
                    new AttemptKey('T-9', 'implement', 2), usage, new RoundExecutor('ghost', null),
                    new ExecutionResult.Completed()))
        }

        then:
        events.size() == 1
        events[0].formattedMessage.contains(", wallTime=${expected}, usage=")
        !events[0].formattedMessage.contains('=null')

        where:
        name | wallTime || expected
        'unreported' | null || '-'
        'reported' | Duration.ofSeconds(42) || 'PT42S'
    }
}
