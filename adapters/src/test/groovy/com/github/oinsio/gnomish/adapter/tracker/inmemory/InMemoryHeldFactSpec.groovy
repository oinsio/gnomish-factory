package com.github.oinsio.gnomish.adapter.tracker.inmemory

import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * The reference adapter's held marker and held fact (FR9, FR16 of add-subscription-limit-gate):
 * the {@code HELD} thread entry carries its condition and nothing else does, {@code markHeld}
 * appends one or rewrites the one its live claim already wrote, and the fact is the newest marker's condition while no claim entry follows it. The
 * port-level properties are the contract suite's ({@code InMemoryTrackerContractSpec}); this spec
 * pins the thread derivation beneath them.
 */
class InMemoryHeldFactSpec extends Specification {

    private static final ConditionIdentity KEY = new ConditionIdentity(new ConditionKey('claude', 'default'), ModelScope.ALL)
    // D20: another limit of the same key is another condition the marker can name
    private static final ConditionIdentity OTHER =
    new ConditionIdentity(new ConditionKey('claude', 'default'), new ModelScope(['fable']))
    private static final TaskSnapshot SNAPSHOT = new TaskSnapshot('PROJ-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'))

    // FR9: a held marker carries its condition; no other entry carries one
    def "an entry names a condition exactly when it is a held marker"() {
        expect:
        CorrespondenceEntry.held(KEY, 'held until 15:00') == new CorrespondenceEntry(CorrespondenceEntry.Kind.HELD, 'held until 15:00', KEY)
        new CorrespondenceEntry(CorrespondenceEntry.Kind.NOTE, 'a note').held() == null

        when:
        new CorrespondenceEntry(kind, text, held)

        then:
        thrown(IllegalArgumentException)

        where:
        kind | text | held
        CorrespondenceEntry.Kind.HELD | 'held' | null
        CorrespondenceEntry.Kind.NOTE | 'note' | KEY
        CorrespondenceEntry.Kind.HELD | ' ' | KEY
        CorrespondenceEntry.Kind.NOTE | ' ' | null
    }

    // FR9: the newest marker names the fact; only a claim after it clears it
    def "the held fact of a thread #shape is #expected"() {
        given: 'the thread spelled as entry names, built here so the data table constructs no entry'
        def task = new TrackedTask(SNAPSHOT, new TrackerTaskState.Ready())
        thread.each { task.note(entry(it)) }

        expect:
        TrackedTaskFacts.heldBy(task) == expected

        where:
        shape | thread || expected
        'with no marker' | ['claim'] || null
        'with a marker after the claim' | ['claim', 'held'] || KEY
        'with a claim after the marker' | ['held', 'claim'] || null
        'with a boundary after the marker' | ['claim', 'held', 'abort'] || KEY
        'with two markers' | ['held', 'claim', 'held-other'] || OTHER
        'with a marker and no claim at all' | ['held'] || KEY
    }

    // FR9, NFR-O2: markHeld appends the marker with the note and changes nothing else
    def "markHeld appends one held marker carrying the note"() {
        given:
        def tracker = new InMemoryTracker()
        def harness = new InMemoryTrackerHarness(tracker)
        def ref = new TaskRef('PROJ-1')
        harness.seedWorkingWithClaim(tracker, ref, 'inst-1')
        def before = harness.thread(ref)

        when:
        tracker.markHeld(ref, KEY, 'held by claude/default until 15:00')

        then:
        harness.thread(ref) == before + [
            CorrespondenceEntry.held(KEY, 'held by claude/default until 15:00')
        ]
        tracker.fetchTask(ref).state() == new TrackerTaskState.Working('inst-1')
    }

    // FR9, NFR-R1: one marker per claim tenure, as GitHub scopes its comment by the epoch
    def "the marker of the live claim in a thread #shape is #expected"() {
        given:
        def task = new TrackedTask(SNAPSHOT, new TrackerTaskState.Ready())
        thread.each { task.note(entry(it)) }
        if (claimed) {
            task.establishClaim(new ClaimMarker('m-1', Instant.EPOCH, 'inst-1', null, new ClaimEpoch(7)))
        }

        expect:
        TrackedTaskFacts.heldOfLiveClaim(task) == expected

        where:
        shape | claimed | thread || expected
        'with a marker after the live claim' | true | ['abort', 'claim', 'held'] || 2
        'with the live claim after the marker' | true | ['held', 'claim'] || -1
        'with no marker under the live claim' | true | ['claim'] || -1
        'with a marker and no claim held' | false | ['claim', 'held'] || -1
    }

    // FR9, NFR-R1 ("Recording twice equals recording once"): the second marker of one claim replaces the first
    def "markHeld under the claim that already wrote a marker rewrites it in place with the latest note"() {
        given:
        def tracker = new InMemoryTracker()
        def harness = new InMemoryTrackerHarness(tracker)
        def ref = new TaskRef('PROJ-1')
        harness.seed(ref, SNAPSHOT, new TrackerTaskState.Ready(), AbortFacts.none())
        tracker.claim(ref, 'inst-1')
        tracker.markHeld(ref, KEY, 'held until 15:00')
        tracker.postNote(ref, 'a later note')
        def before = harness.thread(ref)

        when:
        tracker.markHeld(ref, OTHER, 'held until 16:00')

        then: 'the one marker stands where it stood, naming the latest condition and note'
        harness.thread(ref) == before.collect {
            it.kind() == CorrespondenceEntry.Kind.HELD ? CorrespondenceEntry.held(OTHER, 'held until 16:00') : it
        }
    }

    // FR9, NFR-R1: a seeded claim leaves no claim entry, so its marker opens the thread
    def "markHeld twice under a claim whose marker opens the thread leaves that one marker"() {
        given:
        def tracker = new InMemoryTracker()
        def harness = new InMemoryTrackerHarness(tracker)
        def ref = new TaskRef('PROJ-1')
        harness.seedWorkingWithClaim(tracker, ref, 'inst-1')
        tracker.markHeld(ref, KEY, 'held until 15:00')

        when:
        tracker.markHeld(ref, KEY, 'held until 15:00')

        then:
        harness.thread(ref) == [
            CorrespondenceEntry.held(KEY, 'held until 15:00')
        ]
    }

    // FR9: a marker written with no claim held belongs to no tenure, so it is appended
    def "markHeld with no claim held appends a marker beside the one an earlier tenure wrote"() {
        given:
        def tracker = new InMemoryTracker()
        def harness = new InMemoryTrackerHarness(tracker)
        def ref = new TaskRef('PROJ-1')
        harness.seed(ref, SNAPSHOT, new TrackerTaskState.Ready(), AbortFacts.none())
        tracker.claim(ref, 'inst-1')
        tracker.markHeld(ref, KEY, 'held until 15:00')
        tracker.release(ref)

        when:
        tracker.markHeld(ref, KEY, 'held until 15:00')

        then:
        harness.thread(ref).count {
            it.kind() == CorrespondenceEntry.Kind.HELD
        } == 2
    }

    def "markHeld of a task the tracker does not hold is refused"() {
        when:
        new InMemoryTracker().markHeld(new TaskRef('PROJ-404'), KEY, 'held')

        then:
        thrown(NoSuchTrackedTaskException)
    }

    private static CorrespondenceEntry entry(String name) {
        switch (name) {
            case 'claim': return new CorrespondenceEntry(CorrespondenceEntry.Kind.CLAIM, 'claimed by inst-1')
            case 'abort': return new CorrespondenceEntry(CorrespondenceEntry.Kind.ABORT, 'abort')
            case 'held': return CorrespondenceEntry.held(KEY, 'held')
            default: return CorrespondenceEntry.held(OTHER, 'held')
        }
    }
}
