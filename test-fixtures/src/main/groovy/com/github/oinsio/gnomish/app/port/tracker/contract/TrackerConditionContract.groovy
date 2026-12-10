package com.github.oinsio.gnomish.app.port.tracker.contract

import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.ClaimResult
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState

/**
 * A condition task is never a task, as every adapter reports it (tracker-port spec, "A condition
 * task is never a task"; with its four predecessors {@link TrackerConditionRecordContract},
 * {@link TrackerConditionCloseContract}, {@link TrackerHeldMarkerContract} and
 * {@link TrackerHeldFactContract}, "Contract suite covers the condition surface"): no task reading reports a condition task whatever state it
 * wears — the open and ready listings omit it, a fetch reports it as {@code Gone}, and a claim
 * never acquires it.
 *
 * <p>Two seeding seams are new here: {@link #putReadyStateOnCondition}, a human putting the ready
 * state on a condition task, and {@link #asTaskRef}, the task reference a caller holds when it
 * names the condition task's tracker item as a task (a {@code take <ref>} naming one, FR15).
 *
 * <p>The last link of the chain {@link TrackerContract} describes: the concrete adapter specs
 * extend this class, so the whole suite runs against every adapter.
 *
 * <p>Implements FR15, FR16 of add-subscription-limit-gate.
 */
abstract class TrackerConditionContract extends TrackerHeldFactContract {

    /**
     * Simulates a human putting the tracker's ready state on the condition task {@code ref} in the
     * tracker's own interface, outside the port. Touches nothing but that condition task.
     */
    protected abstract void putReadyStateOnCondition(Tracker adapter, ConditionRef ref)

    /** The task reference that names the condition task {@code ref}'s tracker item as a task. */
    protected abstract TaskRef asTaskRef(Tracker adapter, ConditionRef ref)

    // FR15, D9: a called human puts the condition task in the needs-human state a parked task
    //     wears, and the open listing still omits it ("A condition that called a human is not an
    //     open task")
    def "a condition that called a human is not an open task"() {
        given: 'one open task, and a condition a human was called on'
        def tracker = arrange()
        assumeProducible(tracker, 'Tracker', 'condition open-listing fixture')
        def adapter = tracker.get()
        def task = new TaskRef('fixture:condition-open-task')
        seedWorkingWithClaim(adapter, task, 'instance-a')
        adapter.callHumanOnCondition(adapter.recordCondition(null, QUOTA, TEXT))

        expect:
        adapter.listOpen()*.ref() == [task]
    }

    // FR15: whatever state label a human puts on it ("A condition wearing the ready state is not
    //     a ready task")
    def "a condition wearing the ready state is not a ready task"() {
        given: 'one ready task, and a condition a human put the ready state on'
        def tracker = arrange()
        assumeProducible(tracker, 'Tracker', 'condition ready-listing fixture')
        def adapter = tracker.get()
        def task = new TaskRef('fixture:condition-ready-task')
        seedTask(adapter, task, new TrackerTaskState.Ready(), AbortFacts.none())
        putReadyStateOnCondition(adapter, adapter.recordCondition(null, QUOTA, TEXT))

        expect:
        adapter.listReady(10)*.ref() == [task]
    }

    // FR15 ("A condition task fetched as a task is gone")
    def "a condition task fetched as a task is Gone"() {
        given:
        def tracker = arrange()
        assumeProducible(tracker, 'Tracker', 'condition fetch fixture')
        def adapter = tracker.get()
        def ref = adapter.recordCondition(null, QUOTA, TEXT)

        expect:
        adapter.fetchTask(asTaskRef(adapter, ref)).state() == new TrackerTaskState.Gone()
    }

    // FR15: claim SHALL never acquire a condition task; the condition task is left as it was
    def "a claim never acquires a condition task"() {
        given:
        def tracker = arrange()
        assumeProducible(tracker, 'Tracker', 'condition claim fixture')
        def adapter = tracker.get()
        def ref = adapter.recordCondition(null, QUOTA, TEXT)
        def before = adapter.listConditions()

        when: 'a claim names it, and is refused by a result or by an exception'
        ClaimResult result = null
        try {
            result = adapter.claim(asTaskRef(adapter, ref), 'instance-a')
        } catch (RuntimeException ignored) {
            result = null
        }

        then:
        !(result instanceof ClaimResult.Acquired)
        adapter.listConditions() == before
        adapter.fetchTask(asTaskRef(adapter, ref)).state() == new TrackerTaskState.Gone()
    }
}
