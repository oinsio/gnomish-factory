package com.github.oinsio.gnomish.app.port.tracker.contract

import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.app.port.tracker.ConditionReading
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef
import com.github.oinsio.gnomish.app.port.tracker.ConditionText
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.engine.ModelScope
import java.time.Instant

/**
 * How every adapter records and lists condition tasks (tracker-port spec, "Condition tasks are a
 * port surface"): a recorded condition is listed with the record as written, an update replaces
 * the record of the open condition task it names, two records of one key stay two entries, and the
 * listing reads no task. The port folds and judges nothing, so every property here asserts raw
 * entries, never a folded view.
 *
 * <p>{@link #taskReadsDuring} is the one seeding seam this link adds: the adapter's own count of
 * reads of one task.
 *
 * <p>Implements FR16, NFR-P1 of add-subscription-limit-gate.
 */
abstract class TrackerConditionRecordContract extends TrackerCirculationContract {

    static final ConditionKey KEY = new ConditionKey('claude', 'default')
    static final ConditionText TEXT =
    new ConditionText('provider hold: claude/default', 'Held until the reset time; close this task to end the hold.')
    static final ConditionRecord QUOTA = record('quota', new ModelScope(['opus']), Instant.parse('2026-12-09T15:00:00Z'), 1)

    /**
     * Runs {@code action} against {@code adapter} and returns the number of reads of one task the
     * adapter made while it ran: a read of a task's own item or of its thread (on GitHub a request
     * for one issue or for its comments; in memory a lookup of one task entry). A listing request
     * that names no single task is not a read of a task.
     */
    protected abstract int taskReadsDuring(Tracker adapter, Closure<?> action)

    static ConditionRecord record(String reason, ModelScope scope, Instant resetsAt, int strikes) {
        new ConditionRecord(KEY, reason, scope, resetsAt, strikes, 'instance-a', Instant.parse('2026-12-09T10:00:00Z'))
    }

    static Map<ConditionRef, ConditionReading> readings(Tracker adapter) {
        adapter.listConditions().collectEntries { [(it.ref()): it.reading()] }
    }

    // FR16: what was written is what is listed, field for field ("A recorded condition is listed")
    def "a recorded condition is listed with the record that was written, #shape"() {
        given:
        def tracker = arrange()
        assumeProducible(tracker, 'Tracker', 'condition record fixture')
        def adapter = tracker.get()

        when:
        def ref = adapter.recordCondition(null, written, TEXT)

        then:
        readings(adapter) == [(ref): new ConditionReading.Written(written)]

        where:
        shape | written
        'a model scope and a reset time' | QUOTA
        'every model and no reset time' | record('credit', ModelScope.ALL, null, 0)
    }

    // FR5, FR16: an update names the open condition task and replaces its record in place
    def "recording over an open condition replaces its record and keeps its reference"() {
        given:
        def tracker = arrange()
        assumeProducible(tracker, 'Tracker', 'condition update fixture')
        def adapter = tracker.get()
        def ref = adapter.recordCondition(null, QUOTA, TEXT)
        def later = record('quota', new ModelScope(['opus']), Instant.parse('2026-12-09T20:00:00Z'), 2)

        when:
        def updated = adapter.recordCondition(ref, later, TEXT)

        then:
        updated == ref
        readings(adapter) == [(ref): new ConditionReading.Written(later)]
    }

    // FR16, D10: the port does not fold; which records are one condition is core policy
    //     ("Two records of one account are both listed")
    def "two records of one executor and account are both listed, unfolded"() {
        given:
        def tracker = arrange()
        assumeProducible(tracker, 'Tracker', 'condition duplicate fixture')
        def adapter = tracker.get()
        def later = record('quota', ModelScope.ALL, Instant.parse('2026-12-09T18:00:00Z'), 3)

        when:
        def first = adapter.recordCondition(null, QUOTA, TEXT)
        def second = adapter.recordCondition(null, later, TEXT)

        then:
        first != second
        readings(adapter) == [(first): new ConditionReading.Written(QUOTA), (second): new ConditionReading.Written(later)]
    }

    // NFR-P1, FR16: one listing whatever the number of tasks ("Listing conditions costs no read per task")
    def "listing the conditions in a tracker of fifty ready tasks reads no task"() {
        given:
        def tracker = arrange()
        assumeProducible(tracker, 'Tracker', 'condition listing cost fixture')
        def adapter = tracker.get()
        (1..50).each {
            seedTask(adapter, new TaskRef("fixture:condition-cost-${it}"), new TrackerTaskState.Ready(), AbortFacts.none())
        }
        def ref = adapter.recordCondition(null, QUOTA, TEXT)
        def listed = []

        when:
        def reads = taskReadsDuring(adapter) {
            listed = adapter.listConditions()
        }

        then:
        reads == 0
        listed*.ref() == [ref]
    }
}
