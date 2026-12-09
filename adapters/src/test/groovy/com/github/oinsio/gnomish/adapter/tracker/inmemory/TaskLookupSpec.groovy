package com.github.oinsio.gnomish.adapter.tracker.inmemory

import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.ClaimFacts
import com.github.oinsio.gnomish.app.port.tracker.StateLabels
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot
import com.github.oinsio.gnomish.app.port.tracker.TrackerFacts
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.util.function.Supplier
import spock.lang.Specification

/**
 * The reference adapter's one road to a single task (NFR-P1, FR16 of add-subscription-limit-gate):
 * every port operation that names a task reads it once through {@link TaskLookup}, and a listing
 * reads none — the count the contract suite's cost properties compare.
 */
class TaskLookupSpec extends Specification {

    private static final TaskRef REF = new TaskRef('PROJ-1')

    private final InMemoryTracker tracker = new InMemoryTracker()

    def setup() {
        new InMemoryTrackerHarness(tracker).seed(REF, new TaskSnapshot('PROJ-1', UntrustedText.tracker('t'), UntrustedText.tracker('b')),
                new TrackerTaskState.Ready(), AbortFacts.none())
    }

    def "#operation reads #expected task(s)"() {
        when:
        def reads = readsDuring { call(tracker) }

        then:
        reads == expected

        where:
        operation | call || expected
        'fetchTask' | { InMemoryTracker t -> t.fetchTask(REF) } || 1
        'fetchTask of an unknown ref' | { InMemoryTracker t ->
            t.fetchTask(new TaskRef('PROJ-404'))
        } || 1
        'claim' | { InMemoryTracker t -> t.claim(REF, 'inst-1') } || 1
        'heartbeat' | { InMemoryTracker t -> t.heartbeat(REF, 'beat') } || 1
        'removeStaleClaim' | { InMemoryTracker t ->
            t.removeStaleClaim(REF, new ClaimFacts.None())
        } || 1
        'repairIndex' | { InMemoryTracker t ->
            t.repairIndex(REF, new TrackerFacts(StateLabels.readyOnly(), new ClaimFacts.None(), null))
        } || 1
        'collectDecisions' | { InMemoryTracker t ->
            t.collectDecisions(REF)
        } || 1
        'listReady' | { InMemoryTracker t -> t.listReady(10) } || 0
        'listOpen' | { InMemoryTracker t -> t.listOpen() } || 0
        'listConditions' | { InMemoryTracker t -> t.listConditions() } || 0
    }

    def "require of a ref the map does not hold is refused after one read"() {
        given:
        def lookup = new TaskLookup([:])

        when:
        lookup.require(new TaskRef('PROJ-404'))

        then:
        thrown(NoSuchTrackedTaskException)
        lookup.reads() == 1
    }

    private int readsDuring(Closure<?> action) {
        Supplier<Integer> reads = { -> tracker.lookup.reads() }
        int before = tracker.withLock(reads)
        action.call()
        tracker.withLock(reads) - before
    }
}
