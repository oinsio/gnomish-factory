package com.github.oinsio.gnomish.app.port.tracker

import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import java.time.Instant
import spock.lang.Specification

/**
 * FR16 of add-subscription-limit-gate over FR8, D12 of add-serve-observability: the health
 * decorator forwards the condition-task surface of the port as it forwards every task operation —
 * each call reaches the delegate with its own arguments, a value comes back unchanged, and a
 * failure counts toward the tracker's failure streak like any other call.
 */
class TrackerHealthTrackerConditionSpec extends Specification {

    private static final TaskRef REF = new TaskRef('PROJ-1')
    private static final ConditionRef CONDITION = new ConditionRef('PROJ-7')
    private static final ConditionKey KEY = new ConditionKey('claude', 'default')
    private static final ConditionRecord RECORD =
    new ConditionRecord(KEY, 'quota', ModelScope.ALL, null, 0, 'factory-abc123', Instant.EPOCH)
    private static final ConditionIdentity HELD = RECORD.identity()
    private static final ConditionText TEXT = new ConditionText('held', 'close it to end the hold')

    private Tracker delegate = Mock()
    private VirtualClock clock = new VirtualClock()
    private TrackerHealthTracker tracker = new TrackerHealthTracker(delegate, clock)

    def "every condition operation is delegated with its own arguments"() {
        when:
        tracker.listConditions()
        tracker.recordCondition(CONDITION, RECORD, TEXT)
        tracker.recordCondition(null, RECORD, TEXT)
        tracker.closeCondition(CONDITION)
        tracker.callHumanOnCondition(CONDITION)
        tracker.markHeld(REF, HELD, 'held until 15:00')

        then:
        1 * delegate.listConditions()
        1 * delegate.recordCondition(CONDITION, RECORD, TEXT)
        1 * delegate.recordCondition(null, RECORD, TEXT)
        1 * delegate.closeCondition(CONDITION)
        1 * delegate.callHumanOnCondition(CONDITION)
        1 * delegate.markHeld(REF, HELD, 'held until 15:00')
        0 * delegate._
    }

    def "a condition read and a condition write return the delegate's own values"() {
        given:
        def listed = [
            new ConditionTask(CONDITION, new ConditionReading.Written(RECORD), false)
        ]
        delegate.listConditions() >> listed
        delegate.recordCondition(null, RECORD, TEXT) >> CONDITION

        expect:
        tracker.listConditions().is(listed)
        tracker.recordCondition(null, RECORD, TEXT).is(CONDITION)
    }

    def "a failing #operation counts toward the failure streak and a success after it resets it"() {
        given:
        def failure = new TrackerUnavailableException('down')

        when:
        call(tracker)

        then:
        1 * delegate./${operation}/(*_) >> { throw failure }
        def thrownFailure = thrown(TrackerUnavailableException)
        thrownFailure.is(failure)
        tracker.consecutiveFailures() == 1

        when:
        call(tracker)

        then:
        tracker.consecutiveFailures() == 0
        tracker.lastSuccessAt() == clock.instant()

        where:
        operation | call
        'listConditions' | { TrackerHealthTracker t ->
            t.listConditions()
        }
        'recordCondition' | { TrackerHealthTracker t ->
            t.recordCondition(null, RECORD, TEXT)
        }
        'closeCondition' | { TrackerHealthTracker t ->
            t.closeCondition(CONDITION)
        }
        'callHumanOnCondition' | { TrackerHealthTracker t ->
            t.callHumanOnCondition(CONDITION)
        }
        'markHeld' | { TrackerHealthTracker t ->
            t.markHeld(REF, HELD, 'note')
        }
    }
}
