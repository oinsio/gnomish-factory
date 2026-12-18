package com.github.oinsio.gnomish.app.port

import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import spock.lang.Specification

/**
 * FR7, NFR-R2 of make-checkpoint-gate-durable: the resumed write's refusal names the task and why
 * nothing was written — the tip records no outcome to consume.
 */
class ResumedWriteRefusedExceptionSpec extends Specification {

    def "FR7: the refusal names the task and the null outcome it was decided on"() {
        when:
        def refused = new ResumedWriteRefusedException('PROJ-1')

        then:
        refused.message.contains('"PROJ-1"')
        refused.message.contains('no outcome to consume')
    }

    // FR14 of model-task-run-aggregate (design D17): a refusal of an outcome the event does not consume names it
    def "FR14: the refusal of an outcome the event does not consume names the task and that outcome"() {
        when:
        def refused = new ResumedWriteRefusedException('PROJ-1', new RecordedOutcome.Paused('build'))

        then:
        refused.message == ('resumed write refused for task "PROJ-1": the branch tip records the outcome Paused,'
                + ' which this event does not consume')
    }
}
