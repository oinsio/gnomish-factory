package com.github.oinsio.gnomish.adapter.git

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import spock.lang.Specification

/**
 * FR2 of fix-untruthful-operator-reports (design D6, D10): the one emitter of the lifecycle anchor
 * logs one INFO line naming the task and the event by its word.
 */
class LifecycleAnchorSpec extends Specification {

    def "FR2: the anchor names the task and #event by its word, at INFO"() {
        given:
        def capture = LogCaptureSupport.attach(LifecycleAnchor)

        when:
        LifecycleAnchor.written('PROJ-1', event)

        then:
        capture.list.size() == 1
        capture.list[0].level == Level.INFO
        capture.list[0].formattedMessage == "task lifecycle commit written for task PROJ-1: event=${word}".toString()

        cleanup:
        capture.detach()

        where:
        event | word
        TaskLifecycleEvent.WRITE_CONFIRMED | 'write-confirmed'
        TaskLifecycleEvent.COMPLETED | 'completed'
    }
}
