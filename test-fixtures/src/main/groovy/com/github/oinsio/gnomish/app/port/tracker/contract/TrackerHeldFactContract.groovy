package com.github.oinsio.gnomish.app.port.tracker.contract

import com.github.oinsio.gnomish.app.port.tracker.ClaimResult
import com.github.oinsio.gnomish.app.port.tracker.ReadyTask
import com.github.oinsio.gnomish.app.port.tracker.TaskRef

/**
 * The ready listing's held fact, as every adapter reports it (tracker-port spec, "A claimed task can
 * be marked as held by a condition"): each ready entry names the condition of the task's latest held
 * marker — its executor, account and model scope (design D20) — when no claim followed it, derived
 * from the history the listing already reads. The fact is the adapter's; skipping a held task is
 * core policy. The marker's write, and the fixtures this class uses, are
 * {@link TrackerHeldMarkerContract}'s.
 *
 * <p>Implements FR9, FR16, NFR-P1 of add-subscription-limit-gate.
 */
abstract class TrackerHeldFactContract extends TrackerHeldMarkerContract {

    // FR9, FR16, D20 ("A held task is listed with its condition"): the executor, the account and the
    //     model scope read back, for an all-model and a family scope
    def "a held task is listed with its condition once it is ready again (#label scope)"() {
        given: 'a claimed task'
        def tracker = arrange()
        assumeProducible(tracker, 'Tracker', 'held fact fixture')
        def adapter = tracker.get()
        def ref = new TaskRef("fixture:held-listed-${label}")
        claimedBy(adapter, ref, 'instance-a')

        when: 'it is marked as held, its claim released, and it is ready again'
        markHeldAndReturn(adapter, ref, held)

        then:
        def heldBy = entryOf(adapter, ref).heldBy()
        heldBy == held
        heldBy.key() == KEY
        heldBy.scope() == held.scope()

        where:
        label | held
        'all-model' | HELD
        'family' | HELD_FABLE
    }

    // FR9, FR16: the held fact is the latest marker's only while no claim follows it
    //     ("A later claim clears the held fact")
    def "a claim after the held marker clears the held fact"() {
        given: 'a held task, ready again'
        def tracker = arrange()
        assumeProducible(tracker, 'Tracker', 'held fact cleared fixture')
        def adapter = tracker.get()
        def ref = new TaskRef('fixture:held-cleared')
        claimedBy(adapter, ref, 'instance-a')
        markHeldAndReturn(adapter, ref)

        expect:
        entryOf(adapter, ref).heldBy() == HELD

        when: 'it is claimed again and returns to Ready with no new marker'
        assert adapter.claim(ref, 'instance-b') instanceof ClaimResult.Acquired
        releaseAndReturn(adapter, ref)

        then:
        entryOf(adapter, ref).heldBy() == null
    }


    // FR9, FR16, D20 ("A held task is listed with its condition"): two limits of one key held the
    //     task in two tenures — the five-hour all-model limit, then the weekly family limit — and
    //     the listing names the later one
    def "a task held by two conditions of one key in two tenures is listed with the later one"() {
        given: 'a claimed task held by the all-model condition, released and ready again'
        def tracker = arrange()
        assumeProducible(tracker, 'Tracker', 'held fact latest marker fixture')
        def adapter = tracker.get()
        def ref = new TaskRef('fixture:held-latest')
        claimedBy(adapter, ref, 'instance-a')
        markHeldAndReturn(adapter, ref, HELD)

        expect:
        entryOf(adapter, ref).heldBy() == HELD

        when: 'it is claimed again and held by the family condition of the same key'
        assert adapter.claim(ref, 'instance-b') instanceof ClaimResult.Acquired
        markHeldAndReturn(adapter, ref, HELD_FABLE)

        then: 'the listing names the later condition'
        def heldBy = entryOf(adapter, ref).heldBy()
        heldBy == HELD_FABLE
        heldBy.key() == KEY
        heldBy.scope() == HELD_FABLE.scope()
    }

    // FR9, NFR-P1: the fact rides the history listReady already reads ("The held fact costs no
    //     extra read")
    def "the held fact costs listReady no extra read"() {
        given: 'a task claimed, released and ready again, with no held marker'
        def tracker = arrange()
        assumeProducible(tracker, 'Tracker', 'held fact cost fixture')
        def adapter = tracker.get()
        def ref = new TaskRef('fixture:held-cost')
        claimedBy(adapter, ref, 'instance-a')
        releaseAndReturn(adapter, ref)
        def unheldReads = taskReadsDuring(adapter) { adapter.listReady(10) }

        when: 'it is claimed again, marked as held, released and ready again'
        assert adapter.claim(ref, 'instance-b') instanceof ClaimResult.Acquired
        markHeldAndReturn(adapter, ref)
        List<ReadyTask> listed = []
        def heldReads = taskReadsDuring(adapter) {
            listed = adapter.listReady(10)
        }

        then: 'the listing that carries the fact reads exactly what the one without it read'
        listed.find { it.ref() == ref }.heldBy() == HELD
        heldReads == unheldReads
    }
}
