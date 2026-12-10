package com.github.oinsio.gnomish.app.port.tracker.contract

import com.github.oinsio.gnomish.app.port.tracker.ConditionReading
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.domain.engine.ModelScope
import java.time.Instant

/**
 * How a condition task leaves the listing and how it calls a human, as every adapter reports it
 * (tracker-port spec, "Condition tasks are a port surface"): a condition closed by the factory or
 * by a human is no longer listed, a close of a closed condition succeeds and changes nothing, and
 * the tracker's needs-human state is listed as the called-human fact; and a record aimed at a
 * condition task that is not open — closed after the caller listed it, or unknown to the tracker —
 * creates a new one ("A record aimed at a condition that is not open creates one", design D16).
 *
 * <p>Two seeding seams are new here: {@link #closeConditionAsHuman}, a human closing the condition
 * task in the tracker's own interface, outside the port; and {@link #unknownConditionRef}, a
 * reference the adapter never minted.
 *
 * <p>Implements FR5, FR10, FR11, FR16, NFR-R2 of add-subscription-limit-gate.
 */
abstract class TrackerConditionCloseContract extends TrackerConditionRecordContract {

    /**
     * Simulates a human closing the condition task {@code ref} in the tracker's own interface,
     * outside the port. Touches nothing but that condition task.
     */
    protected abstract void closeConditionAsHuman(Tracker adapter, ConditionRef ref)

    /**
     * A condition-task reference spelled as this adapter spells one, that names no condition task
     * the tracker knows: the adapter never minted it. Touches nothing.
     */
    protected abstract ConditionRef unknownConditionRef(Tracker adapter)

    // FR10, FR16: closed by the factory or by a human in the tracker, it leaves the listing
    //     ("A closed condition is not listed")
    def "a condition closed by #closer is not listed"() {
        given: 'two open conditions'
        def tracker = arrange()
        assumeProducible(tracker, 'Tracker', 'condition close fixture')
        def adapter = tracker.get()
        def closed = adapter.recordCondition(null, QUOTA, TEXT)
        def open = adapter.recordCondition(null, QUOTA, TEXT)

        when:
        if (byHuman) {
            closeConditionAsHuman(adapter, closed)
        } else {
            adapter.closeCondition(closed)
        }

        then:
        adapter.listConditions()*.ref() == [open]

        where:
        closer | byHuman
        'the factory' | false
        'a human' | true
    }

    // FR10, FR16: a close of a closed condition succeeds and changes nothing
    //     ("Closing twice equals closing once")
    def "closing an already-closed condition succeeds and changes nothing"() {
        given: 'one closed condition beside an open one'
        def tracker = arrange()
        assumeProducible(tracker, 'Tracker', 'condition double close fixture')
        def adapter = tracker.get()
        def ref = adapter.recordCondition(null, QUOTA, TEXT)
        adapter.recordCondition(null, record('credit', ModelScope.ALL, null, 0), TEXT)
        adapter.closeCondition(ref)
        def before = adapter.listConditions()

        when:
        adapter.closeCondition(ref)

        then:
        noExceptionThrown()
        adapter.listConditions() == before
    }

    // FR11, FR16: the tracker's needs-human state is reported as the called-human fact
    //     ("A called human is visible on the listing")
    def "a condition a human was called on is listed as having called a human"() {
        given:
        def tracker = arrange()
        assumeProducible(tracker, 'Tracker', 'condition called-human fixture')
        def adapter = tracker.get()
        def called = adapter.recordCondition(null, QUOTA, TEXT)
        def quiet = adapter.recordCondition(null, QUOTA, TEXT)

        when:
        adapter.callHumanOnCondition(called)

        then:
        adapter.listConditions().collectEntries {
            [(it.ref()): it.calledHuman()]
        } == [(called): true, (quiet): false]
    }

    // FR5, FR16, NFR-R2, D16: a human closed the condition between the caller's listing and its
    //     write; the record is listed under a new condition task, the closed one is not reopened
    //     ("A record aimed at a closed condition is listed as a new one")
    def "a record aimed at a condition a human closed is listed under a new condition task"() {
        given: 'a condition listed, then closed by a human'
        def tracker = arrange()
        assumeProducible(tracker, 'Tracker', 'condition record-after-close fixture')
        def adapter = tracker.get()
        def closed = adapter.recordCondition(null, QUOTA, TEXT)
        closeConditionAsHuman(adapter, closed)
        def later = record('quota', new ModelScope(['opus']), Instant.parse('2026-12-09T20:00:00Z'), 2)

        when:
        def written = adapter.recordCondition(closed, later, TEXT)

        then:
        written != closed
        readings(adapter) == [(written): new ConditionReading.Written(later)]
    }

    // FR5, FR16, NFR-R2, D16: a reference the tracker does not know is not an error; the record is
    //     listed under a new condition task ("A record aimed at an unknown condition is listed as a
    //     new one")
    def "a record aimed at a condition the tracker does not know is listed under the returned reference"() {
        given:
        def tracker = arrange()
        assumeProducible(tracker, 'Tracker', 'condition record-unknown fixture')
        def adapter = tracker.get()
        def unknown = unknownConditionRef(adapter)

        when:
        def written = adapter.recordCondition(unknown, QUOTA, TEXT)

        then:
        readings(adapter) == [(written): new ConditionReading.Written(QUOTA)]
    }
}
