package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.app.port.tracker.ConditionReading
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef
import com.github.oinsio.gnomish.app.port.tracker.ConditionTask
import com.github.oinsio.gnomish.app.port.tracker.ConditionText
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.status.TrackerCommentLimit
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.time.Instant
import spock.lang.Specification

/**
 * FR16 of add-subscription-limit-gate over NFR-R3, design D16 of add-decision-arbiter: the comment
 * budget backstop reaches the condition-task surface of the port. The text of a recorded condition
 * task leaves within the budget, its title, record and target untouched, with one coded WARN naming
 * the condition task (or, for a new one, its executor); the operations that carry no composed text
 * are forwarded as they are.
 */
class CommentBudgetTrackerConditionSpec extends Specification {

    private static final int BUDGET = TrackerCommentLimit.BUDGET_CHARS
    private static final String LONG = 'HEAD-' + ('x' * BUDGET) + '-TAIL'
    private static final ConditionRef CONDITION = new ConditionRef('PROJ-7')
    private static final ConditionRecord RECORD = new ConditionRecord(
    new ConditionKey('claude', 'default'), 'quota', ModelScope.ALL, null, 0, 'inst-1', Instant.EPOCH)

    def delegate = Mock(Tracker)
    def tracker = new CommentBudgetTracker(delegate)

    def "NFR-R3: a condition text over the budget is cut, naming #subject in one WARN"() {
        given:
        def logs = LogCaptureSupport.attach(CommentBudgetTracker, Level.WARN)
        ConditionText received = null

        when:
        def written = tracker.recordCondition(open, RECORD, new ConditionText('held: claude', LONG))

        then:
        1 * delegate.recordCondition(open, RECORD, _) >> { _, __, ConditionText t ->
            received = t
            CONDITION
        }
        written.is(CONDITION)
        received.title() == 'held: claude'
        received.text().length() <= BUDGET
        received.text().startsWith('HEAD-')
        received.text().endsWith('-TAIL')
        logs.list.size() == 1
        logs.list[0].formattedMessage.startsWith(OperatorEvent.TRACKER_TEXT_CUT_TO_BUDGET.head())
        logs.list[0].formattedMessage.contains("tracker recordCondition of ${subject} carried ${LONG.length()} characters")

        cleanup:
        logs?.detach()

        where:
        open | subject
        CONDITION | 'PROJ-7'
        null | 'claude'
    }

    def "a condition text within the budget is passed as it is, with no WARN"() {
        given:
        def logs = LogCaptureSupport.attach(CommentBudgetTracker, Level.WARN)
        def text = new ConditionText('held: claude', 'y' * BUDGET)

        when:
        tracker.recordCondition(null, RECORD, text)

        then:
        1 * delegate.recordCondition(null, RECORD, text) >> CONDITION
        logs.list.isEmpty()

        cleanup:
        logs?.detach()
    }

    def "the condition operations that carry no composed text are forwarded as they are"() {
        given:
        def listed = [
            new ConditionTask(CONDITION, new ConditionReading.Unreadable(), true)
        ]

        when:
        def result = tracker.listConditions()
        tracker.closeCondition(CONDITION)
        tracker.callHumanOnCondition(CONDITION)

        then:
        1 * delegate.listConditions() >> listed
        1 * delegate.closeCondition(CONDITION)
        1 * delegate.callHumanOnCondition(CONDITION)
        result.is(listed)
    }
}
