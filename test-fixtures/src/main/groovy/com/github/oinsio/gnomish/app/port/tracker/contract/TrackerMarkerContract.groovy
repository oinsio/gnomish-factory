package com.github.oinsio.gnomish.app.port.tracker.contract

import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.AbortRecord
import com.github.oinsio.gnomish.app.port.tracker.RecoveryCause
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant

/**
 * Structural-marker round-trip properties of the {@link Tracker} port
 * contract suite (tracker-port spec, "Port contract spec suite binds every
 * adapter" — structural-marker round-trip; task 2.3, FR4, FR14,
 * NFR-R3). Extends {@link TrackerContract} to reuse its {@code arrange}/
 * {@code seedTask} seams rather than duplicating them.
 *
 * <p>Covers the spec scenario "Fresh instance sees abort history" (a
 * second port call against the same adapter stands in for "a different
 * instance" — the adapter's job is to make its OWN storage recoverable, not
 * to prove multi-instance-ness, which this layer cannot observe). The
 * decision ack has its own link, {@link TrackerDecisionContract}.
 *
 * <p>Implements FR4, FR14, NFR-R3 of add-tracker-port.
 */
abstract class TrackerMarkerContract extends TrackerContract {

    // FR4, FR14, NFR-R3: recordAbort's marker is readable back via fetchTask by a
    //     "different instance" — here, a second port call against the same adapter,
    //     which is exactly what the adapter's own storage must make recoverable
    def "abort facts recorded by one call are readable back through fetchTask"() {
        given: 'a tracker seeded with one Working task and no prior aborts'
        def tracker = arrange()
        assumeProducible(tracker, 'Tracker', 'abort round-trip fixture')
        def adapter = tracker.get()
        def ref = new TaskRef('fixture:abort-round-trip')
        seedTask(adapter, ref, new TrackerTaskState.Working('instance-a'), AbortFacts.none())
        def record = new AbortRecord(UntrustedText.subprocess('build failed'), 'instance-a', Instant.parse('2026-07-20T10:00:00Z'))

        when: 'the abort is recorded and a fresh fetchTask call observes it'
        adapter.recordAbort(ref, record)
        def facts = adapter.fetchTask(ref).abortFacts()

        then: 'the abort count is incremented and the last-abort time reflects the record'
        facts.count() == 1
        facts.lastAbortAt() == record.at()

        and: 'the task is back in Ready, as recordAbort SHALL do in the same operation'
        adapter.fetchTask(ref).state() == new TrackerTaskState.Ready()
    }

    // FR14 of harden-task-branch-contract: the two categories of the unified accounting round-trip
    //     through the adapter's own storage — one counter, with the recovery share readable back
    //     beside the total, so a quarantine report can name crash and repair causes distinctly
    def "the category of each recorded attempt is readable back through fetchTask"() {
        given: 'a tracker seeded with one Working task and no prior attempts'
        def tracker = arrange()
        assumeProducible(tracker, 'Tracker', 'categorized accounting fixture')
        def adapter = tracker.get()
        def ref = new TaskRef('fixture:abort-categories')
        seedTask(adapter, ref, new TrackerTaskState.Working('instance-a'), AbortFacts.none())

        when: 'one failed branch repair and one crashed run are recorded, each ending its tenure'
        adapter.recordAbort(ref, new AbortRecord(UntrustedText.subprocess('repair failed'), 'instance-a',
                Instant.parse('2026-07-20T10:00:00Z'), RecoveryCause.RECOVERY_FAILURE))
        adapter.claim(ref, 'instance-a')
        adapter.recordAbort(ref, new AbortRecord(UntrustedText.subprocess('worktree exploded'), 'instance-a',
                Instant.parse('2026-07-20T11:00:00Z'), RecoveryCause.INSTANCE_CRASH))
        // The same reclaim the progress-reset scenario uses: the streak an adapter reconstructs is
        // the one behind the current claim, so the retrying holder has to hold it to be counted.
        adapter.claim(ref, 'instance-a')
        def facts = adapter.fetchTask(ref).abortFacts()

        then: 'both spend the one counter, and each is attributed to its own category'
        facts.count() == 2
        facts.recoveryCount() == 1
        facts.crashCount() == 1
    }

    // FR3, FR4: recordProgress resets the abort count to zero, observed by a fresh
    //     read — a durable-progress marker anchors "aborts since last progress" to
    //     itself, and does not otherwise touch the task's logical state or claim holder
    def "recordProgress resets the abort count to zero, observed by a fresh fetchTask"() {
        given: 'a tracker seeded with one Working task carrying two prior aborts'
        def tracker = arrange()
        assumeProducible(tracker, 'Tracker', 'progress reset fixture')
        def adapter = tracker.get()
        def ref = new TaskRef('fixture:progress-reset')
        seedTask(adapter, ref, new TrackerTaskState.Working('instance-a'), AbortFacts.none())
        adapter.recordAbort(ref, new AbortRecord(UntrustedText.subprocess('build failed'), 'instance-a', Instant.parse('2026-07-20T10:00:00Z')))
        adapter.claim(ref, 'instance-a')
        adapter.recordAbort(ref, new AbortRecord(UntrustedText.subprocess('flaky network'), 'instance-a', Instant.parse('2026-07-20T11:00:00Z')))
        adapter.claim(ref, 'instance-a')
        // sanity check on the fixture itself: two aborts on record before progress is recorded
        assert adapter.fetchTask(ref).abortFacts().count() == 2

        when: 'progress is recorded and a fresh fetchTask call observes it'
        adapter.recordProgress(ref)
        def facts = adapter.fetchTask(ref).abortFacts()

        then: 'the abort count resets to zero and the last-abort time clears'
        facts.count() == 0
        facts.lastAbortAt() == null

        and: 'the task remains Working, as recordProgress SHALL NOT change logical state or claim holder'
        adapter.fetchTask(ref).state() == new TrackerTaskState.Working('instance-a')
    }
}
