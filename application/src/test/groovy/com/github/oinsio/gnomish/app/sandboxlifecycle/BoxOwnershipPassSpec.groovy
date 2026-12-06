package com.github.oinsio.gnomish.app.sandboxlifecycle

import static com.github.oinsio.gnomish.app.sandboxlifecycle.OwnershipFixture.OTHER
import static com.github.oinsio.gnomish.app.sandboxlifecycle.OwnershipFixture.THIS
import static com.github.oinsio.gnomish.app.sandboxlifecycle.OwnershipFixture.claimed

import com.github.oinsio.gnomish.app.port.tracker.OpenTask
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import java.time.Duration
import spock.lang.Specification

/**
 * FR12, NFR-R3, NFR-C2, design D15 and D18 of harden-verification-integrity (task 3.2): what one
 * pass of {@link BoxOwnership} reads, and when. The tenure book and the instance are read when the
 * pass begins — after the object listing, never when the ownership is built — and the tracker
 * listing is made by the pass itself, at most once, and only when an object reaches the rows that
 * need it. Nothing is carried from one pass to the next.
 */
class BoxOwnershipPassSpec extends Specification {

    static final Duration MIN_AGE = Duration.ofMinutes(5)
    static final Duration OLD = Duration.ofHours(1)

    def book = OwnershipFixture.book([t1: 7L])
    int listings = 0
    int instanceReads = 0
    List<OpenTask> open = []
    def ownership = new BoxOwnership(book, {
        listings++; open
    } as OwnershipListing, {
        instanceReads++; THIS
    } as SweepInstance)

    // Scenario: sandbox/sandbox-lifecycle / One evaluation costs at most one open-task listing
    def "NFR-C2: a pass lists at most once, and not at all while every object is held, young, unstamped or a probe"() {
        when: 'a pass judges objects that need no listing'
        def quiet = ownership.afterListing(MIN_AGE)
        quiet.judge(stamped('t1', THIS, 7))
        quiet.judge(new StampedObject('t9', false, OTHER.value(), new ClaimEpoch(3), Duration.ofMinutes(1)))
        quiet.judge(new StampedObject('t9', false, null, null, OLD))
        quiet.judge(new StampedObject('t9', true, THIS.value(), null, OLD))

        then:
        listings == 0

        when: 'a pass judges three objects that need it'
        def busy = ownership.afterListing(MIN_AGE)
        3.times { busy.judge(stamped('t' + (it + 2), OTHER, 3)) }

        then: 'one listing served them all'
        listings == 1
    }

    // Scenario: sandbox/sandbox-lifecycle / The live key set is recomputed on every evaluation
    def "D15: each pass reads the book and the listing afresh, reusing nothing of an earlier pass"() {
        given:
        def first = ownership.afterListing(MIN_AGE)

        when: 'the tenures and the claim facts change between two passes'
        book.ended('t1', new ClaimEpoch(7))
        book.issued('t2', new ClaimEpoch(8))
        open = [claimed('t3', 3)]
        def second = ownership.afterListing(MIN_AGE)

        then: 'the first pass keeps what it read; the second reads the change'
        first.judge(stamped('t1', THIS, 7)) == OwnershipVerdict.OWNED_BY_TENURE
        second.judge(stamped('t1', THIS, 7)) == OwnershipVerdict.LEFTOVER
        second.judge(stamped('t2', THIS, 8)) == OwnershipVerdict.OWNED_BY_TENURE
        second.judge(stamped('t3', OTHER, 3)) == OwnershipVerdict.OWNED_BY_LISTED_CLAIM
    }

    // Scenario: sandbox/sandbox-lifecycle / Freshly claimed task is protected
    def "D15: a task claimed after the previous pass is protected by the book the next pass reads"() {
        given: 'a pass ran before the claim'
        def before = ownership.afterListing(MIN_AGE)

        when: 'the daemon claims t5 and creates its box, and the next pass runs'
        book.issued('t5', new ClaimEpoch(9))
        def after = ownership.afterListing(MIN_AGE)

        then:
        before.judge(stamped('t5', THIS, 9)) == OwnershipVerdict.LEFTOVER
        after.judge(stamped('t5', THIS, 9)) == OwnershipVerdict.OWNED_BY_TENURE
    }

    def "D14, D18: this instance is read when a pass begins, never when the ownership is built"() {
        expect: 'nothing read at construction'
        instanceReads == 0

        when:
        ownership.afterListing(MIN_AGE)
        ownership.afterListing(MIN_AGE)

        then: 'once per pass'
        instanceReads == 2
    }

    // Scenario: sandbox/sandbox-lifecycle / Fresh observer grants a grace period
    def "D15: a fresh daemon's first pass leaves another instance's object owned while its claim is listed, whatever the claim's age"() {
        given: 'a just-started daemon: its book holds nothing; the other instance\'s claim, last beaten long ago, is listed'
        def fresh = OwnershipFixture.holding([:], [claimed('t4', 3)])

        expect: 'only the claim reaper\'s removal of the claim, after its TTL, would leave it unowned'
        fresh.afterListing(MIN_AGE).judge(stamped('t4', OTHER, 3)) == OwnershipVerdict.OWNED_BY_LISTED_CLAIM
        OwnershipFixture.holding([:], []).afterListing(MIN_AGE).judge(stamped('t4', OTHER, 3)) == OwnershipVerdict.UNOWNED
    }

    // Scenario: sandbox/sandbox-lifecycle / Empty claim list is a real verdict
    def "NFR-R1: a listing that answers with no claims is a verdict, never a failed listing"() {
        given: 'the tracker answers, listing no open task at all'
        def pass = OwnershipFixture.holding([:], []).afterListing(MIN_AGE)

        expect: 'tracked objects needing the listing are judged unowned, not unjudged'
        pass.judge(stamped('t4', OTHER, 3)) == OwnershipVerdict.UNOWNED
        pass.judge(stamped('t4', THIS, 3)) == OwnershipVerdict.LEFTOVER
        OwnershipFixture.listingFails().afterListing(MIN_AGE).judge(stamped('t4', OTHER, 3)) == OwnershipVerdict.NO_LISTING
    }

    def "the run pass's ownership judges no tracked object"() {
        expect:
        SweepOwnership.NONE.afterListing(MIN_AGE).judge(stamped('t1', THIS, 7)) == OwnershipVerdict.NO_LISTING
    }

    private static StampedObject stamped(String task, def instance, long epoch) {
        new StampedObject(task, false, instance.value(), new ClaimEpoch(epoch), OLD)
    }
}
