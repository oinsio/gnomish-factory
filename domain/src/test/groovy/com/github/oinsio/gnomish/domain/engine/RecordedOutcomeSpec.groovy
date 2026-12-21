package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR9, FR14 of model-task-run-aggregate (design D17, task 9.5): the recorded form of an outcome,
 * the value a run's {@code End} carries. Each of the four kinds keeps the fields the branch records
 * and drops what the branch does not: the final state and the final context, which the run holds on
 * its own, and the structure of the abort's attempt key, which the record keeps as its label.
 */
class RecordedOutcomeSpec extends Specification {

    private static final TaskState STATE = StartStates.at('build')

    def "the recorded form of #kind keeps what the branch records"() {
        expect:
        RecordedOutcome.of(outcome) == recorded

        where:
        kind | outcome || recorded
        'Completed' | new TaskOutcome.Completed(STATE, FinalContextFixture.ANY) || new RecordedOutcome.Completed()
        'Paused' | new TaskOutcome.Paused(STATE, FinalContextFixture.ANY, 'build') || new RecordedOutcome.Paused('build')
        'Escalated' | new TaskOutcome.Escalated(STATE, FinalContextFixture.ANY, REPORT) || new RecordedOutcome.Escalated(REPORT)
        'Aborted' | new TaskOutcome.Aborted(STATE, FinalContextFixture.ANY, KEY, UntrustedText.subprocess('disk full')) || new RecordedOutcome.Aborted(KEY.toString(), UntrustedText.subprocess('disk full'))
    }

    private static final EscalationReport REPORT = new EscalationReport.AttemptsExhausted(3)
    private static final AttemptKey KEY = new AttemptKey('TASK-1', 'build', 0)
}
