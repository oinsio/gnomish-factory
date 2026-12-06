package com.github.oinsio.gnomish.app.lease

import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import spock.lang.Specification

/**
 * NFR-R3, FR12, design D15 as amended 2026-11-30 of harden-verification-integrity (task 3.1a; ADR
 * 0021 decision 7): the tenure book's read side for the sweep — the (task, epoch) pairs of this
 * instance's live tenures at one read, matched by the base task key an object's labels name and the
 * epoch it carries.
 */
class LiveTenuresSpec extends Specification {

    def book = new ClaimEpochBook()

    def "NFR-R3: a live tenure holds its task under its own epoch, and under no other"() {
        given:
        book.issued('org/repo#7', new ClaimEpoch(41))

        when:
        def tenures = book.liveTenures()

        then: 'matched by the key the task id sanitizes to, the one every object of its boxes carries'
        tenures.holds(TaskIdSanitizer.sanitize('org/repo#7'), new ClaimEpoch(41))
        !tenures.isEmpty()

        and: 'another epoch of the task is a former tenure, and another task is none of this one'
        !tenures.holds(TaskIdSanitizer.sanitize('org/repo#7'), new ClaimEpoch(40))
        !tenures.holds(TaskIdSanitizer.sanitize('org/repo#8'), new ClaimEpoch(41))

        and: 'the raw task id is not the key an object carries'
        !tenures.holds('org/repo#7', new ClaimEpoch(41))
    }

    def "NFR-R3, D15: the read is a snapshot — a tenure ended or issued after it does not change it"() {
        given:
        book.issued('PROJ-1', new ClaimEpoch(7))
        def before = book.liveTenures()

        when:
        book.ended('PROJ-1', new ClaimEpoch(7))
        book.issued('PROJ-2', new ClaimEpoch(9))

        then:
        before.holds('PROJ-1', new ClaimEpoch(7))
        !before.holds('PROJ-2', new ClaimEpoch(9))

        and: 'the next read sees the end and the new tenure'
        !book.liveTenures().holds('PROJ-1', new ClaimEpoch(7))
        book.liveTenures().holds('PROJ-2', new ClaimEpoch(9))
    }

    def "NFR-R3: a reclaim replaces the tenure the read holds"() {
        given:
        book.issued('PROJ-1', new ClaimEpoch(7))
        book.issued('PROJ-1', new ClaimEpoch(8))

        expect:
        !book.liveTenures().holds('PROJ-1', new ClaimEpoch(7))
        book.liveTenures().holds('PROJ-1', new ClaimEpoch(8))
    }

    def "NFR-R3: no tenure at all reads empty, as the book of a process that just started"() {
        expect:
        book.liveTenures().isEmpty()

        when:
        book.issued('PROJ-1', new ClaimEpoch(7))
        book.ended('PROJ-1', new ClaimEpoch(7))

        then:
        book.liveTenures().isEmpty()
    }

    def "a task id that names no box is left out of the read rather than failing the pass"() {
        given:
        book.issued('', new ClaimEpoch(3))
        book.issued('PROJ-1', new ClaimEpoch(7))

        when:
        def tenures = book.liveTenures()

        then:
        noExceptionThrown()
        tenures.holds('PROJ-1', new ClaimEpoch(7))
        !tenures.holds('', new ClaimEpoch(3))
    }
}
