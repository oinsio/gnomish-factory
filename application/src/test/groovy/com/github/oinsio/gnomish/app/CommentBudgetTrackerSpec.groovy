package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.tracker.AbortRecord
import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.app.port.tracker.HeartbeatResult
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.port.tracker.RecoveryCause
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.status.TrackerCommentLimit
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * NFR-R3, design D16 of add-decision-arbiter: the comment budget backstop — every text-carrying
 * operation of the tracker port leaves within {@link TrackerCommentLimit#BUDGET_CHARS}, an over-long
 * text with its head and tail around one line naming the removed length, and one coded WARN naming
 * the operation and the task; every other operation is forwarded as it is.
 */
class CommentBudgetTrackerSpec extends Specification {

    private static final int BUDGET = TrackerCommentLimit.BUDGET_CHARS
    private static final TaskRef REF = new TaskRef('PROJ-9')
    private static final String LONG = 'HEAD-' + ('x' * BUDGET) + '-TAIL'

    def delegate = Mock(Tracker)
    def tracker = new CommentBudgetTracker(delegate)

    def "NFR-R3: #operation over the budget is cut head and tail around the removed length, with one WARN"() {
        given:
        def logs = LogCaptureSupport.attach(CommentBudgetTracker, Level.WARN)
        String received = null

        when:
        call(tracker, LONG)

        then:
        1 * delegate."${operation}"(*_) >> { args ->
            received = args.find {
                it instanceof String && it.length() > 100
            }
            operation == 'heartbeat' ? new HeartbeatResult.ClaimGone() : null
        }
        received.length() <= BUDGET
        received.startsWith('HEAD-')
        received.endsWith('-TAIL')
        received.contains(' characters omitted]')

        and: 'one WARN, coded, naming the operation, the task and the lengths, never the text'
        logs.list.size() == 1
        logs.list[0].level == Level.WARN
        logs.list[0].formattedMessage.startsWith(OperatorEvent.TRACKER_TEXT_CUT_TO_BUDGET.head())
        logs.list[0].formattedMessage.contains("tracker ${operation} of PROJ-9 carried ${LONG.length()} characters")
        logs.list[0].formattedMessage.contains("budget of ${BUDGET}; published ${received.length()}")
        !logs.list[0].formattedMessage.contains('HEAD-')

        cleanup:
        logs?.detach()

        where:
        operation | call
        'park' | { Tracker t, String s ->
            t.park(REF, ParkReason.ESCALATION, s)
        }
        'finish' | { Tracker t, String s -> t.finish(REF, s) }
        'declineFinished' | { Tracker t, String s -> t.declineFinished(REF, s) }
        'acknowledgeDecision' | { Tracker t, String s ->
            t.acknowledgeDecision(REF, s)
        }
        'postNote' | { Tracker t, String s -> t.postNote(REF, s) }
        'heartbeat' | { Tracker t, String s -> t.heartbeat(REF, s) }
        // FR9, NFR-O2 of add-subscription-limit-gate: the held marker's note is a comment too
        'markHeld' | { Tracker t, String s ->
            t.markHeld(REF, new ConditionIdentity(new ConditionKey('claude', 'default'), ModelScope.ALL), s)
        }
    }

    def "NFR-R3: a text exactly at the budget passes as it is, with no WARN"() {
        given:
        def logs = LogCaptureSupport.attach(CommentBudgetTracker, Level.WARN)
        def atBudget = 'y' * BUDGET

        when:
        tracker.park(REF, ParkReason.CHECKPOINT, atBudget)
        tracker.postNote(REF, 'short')

        then:
        1 * delegate.park(REF, ParkReason.CHECKPOINT, { it.is(atBudget) })
        1 * delegate.postNote(REF, 'short')
        logs.list.isEmpty()

        cleanup:
        logs?.detach()
    }

    def "a heartbeat returns the adapter's answer, cut or not"() {
        given:
        def gone = new HeartbeatResult.ClaimGone()

        when:
        def result = tracker.heartbeat(REF, payload)

        then:
        1 * delegate.heartbeat(REF, _) >> gone
        result.is(gone)

        where:
        payload << ['{"stage":"build"}', LONG]
    }

    def "NFR-R3: an abort cause over the budget is cut, the record's other fields kept"() {
        given:
        def logs = LogCaptureSupport.attach(CommentBudgetTracker, Level.WARN)
        def at = Instant.parse('2026-12-07T10:00:00Z')
        def record = new AbortRecord(UntrustedText.subprocess(LONG), 'inst-1', at, RecoveryCause.INSTANCE_CRASH)
        AbortRecord received = null

        when:
        tracker.recordAbort(REF, record)

        then:
        1 * delegate.recordAbort(REF, _) >> { _, AbortRecord r -> received = r }
        received.cause().length() <= BUDGET
        received.cause().contains('HEAD-')
        received.cause().contains('-TAIL')
        received.instance() == 'inst-1'
        received.at() == at
        received.category() == RecoveryCause.INSTANCE_CRASH
        logs.list*.formattedMessage == [
            OperatorEvent.TRACKER_TEXT_CUT_TO_BUDGET.head() +
            "tracker recordAbort of PROJ-9 carried ${LONG.length()} characters, over the comment budget of " +
            "${BUDGET}; published ${received.cause().length()} — its head and tail around one line naming the removed length"
        ]

        cleanup:
        logs?.detach()
    }

    def "NFR-R3: an abort cause within the budget is the same record"() {
        given:
        def record = new AbortRecord(UntrustedText.subprocess('x' * BUDGET), 'inst-1', Instant.EPOCH)

        when:
        tracker.recordAbort(REF, record)

        then:
        1 * delegate.recordAbort(REF, { it.is(record) })
    }
}
