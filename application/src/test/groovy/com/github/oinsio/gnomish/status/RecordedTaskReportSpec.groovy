package com.github.oinsio.gnomish.status

import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.git.TaskRecord
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * The report {@code gnomish status <task>} builds from what one commit of the task branch records
 * and a reading of the task's law.
 *
 * <p>Implements FR16 of add-signal-transitions (task 4.5); FR5, FR13 of add-git-workflow.
 */
class RecordedTaskReportSpec extends Specification {

    private static final EscalationReport ESCALATION = new EscalationReport.AttemptsExhausted(2)

    private static final Denial DENIAL = Denial.unidentified(new Finding('egress denied: a.example:443', 'a.example:443', null))

    private static TaskRecord record(RecordedOutcome outcome, EscalationReport lastEscalation) {
        new TaskRecord(StatusTransitionsFixture.CONTEXT, 'abc', Instant.EPOCH, outcome, lastEscalation, false,
                new BasePin('main', BaseRefKind.BRANCH, BaseRule.REPOSITORY_DEFAULT_BRANCH), [DENIAL])
    }

    def "FR16: the report carries the recorded facts and the standing against the reading it was given"() {
        given:
        def state = StatusTransitionsFixture.gated()

        when:
        def report = RecordedTaskReport.of(record(null, ESCALATION), state, LawReadings.AT_COMMIT)

        then:
        report == StatusReport.build(StatusTransitionsFixture.CONTEXT, state, LawReadings.AT_COMMIT, ESCALATION, null, [DENIAL])
        report.standing().law() == LawReadings.AT_COMMIT
    }

    def "FR5: a recorded outcome is shown as the report's own: #recorded.class.simpleName"() {
        expect:
        RecordedTaskReport.of(record(recorded, ESCALATION), StatusTransitionsFixture.gated(), LawReadings.NOT_READ).outcome() == shown

        where:
        recorded | shown
        new RecordedOutcome.Completed() | new Outcome.Completed()
        new RecordedOutcome.Paused('release') | new Outcome.Paused('release')
        new RecordedOutcome.Escalated(ESCALATION) | new Outcome.Escalated(ESCALATION)
        new RecordedOutcome.Aborted('build#1', UntrustedText.subprocess('disk full')) |
                new Outcome.Aborted(new AttemptKey(StatusTransitionsFixture.CONTEXT.taskId(), 'build#1', 0), UntrustedText.subprocess('disk full'))
    }

    def "an escalated record with no escalation report is broken, and says which task"() {
        when:
        RecordedTaskReport.of(record(new RecordedOutcome.Escalated(ESCALATION), null), StatusTransitionsFixture.gated(), LawReadings.NOT_READ)

        then:
        def broken = thrown(IllegalStateException)
        broken.message.contains(StatusTransitionsFixture.CONTEXT.taskId())
    }
}
