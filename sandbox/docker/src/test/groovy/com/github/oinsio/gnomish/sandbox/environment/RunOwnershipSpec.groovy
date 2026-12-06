package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import spock.lang.Specification

/**
 * FR11, design D14 as amended of harden-verification-integrity: {@link RunOwnership#stampFor}
 * builds the three forms of {@link BoxStamp} — a {@code tracked} stamp with the epoch the tenure
 * book holds at that moment, a {@code manual} stamp with none, and the readiness probe's — and
 * refuses a {@code tracked} stamp the book holds no epoch for.
 */
class RunOwnershipSpec extends Specification {

    static final BoxName BOX = BoxNames.name('k1', ObjectRole.JUDGE)

    def "FR11: a tracked stamp carries the box's key, the role asked for, the instance and the book's epoch"() {
        when:
        def stamp = RunOwnership.of(OwnershipMode.TRACKED, 'proj-1', StampFixture.INSTANCE, 'T-1', { String id ->
            id == 'T-1' ? Optional.of(new ClaimEpoch(9L)) : Optional.empty()
        } as ClaimEpochSource).stampFor(BOX, ObjectRole.GUARD)

        then:
        stamp.environmentKey() == 'k1-j'
        stamp.ownership() == new ObjectOwnership(OwnershipMode.TRACKED, 'proj-1')
        stamp.role() == ObjectRole.GUARD
        stamp.instance() == StampFixture.INSTANCE
        stamp.epoch() == Optional.of(new ClaimEpoch(9L))
    }

    def "FR11: a tracked stamp for a task the book holds no epoch for is refused"() {
        when:
        RunOwnership.of(OwnershipMode.TRACKED, 'proj-1', StampFixture.INSTANCE, 'T-1', ClaimEpochSource.NONE)
                .stampFor(BOX, ObjectRole.MAIN_BOX)

        then:
        def e = thrown(IllegalStateException)
        e.message.contains('T-1')
        e.message.contains('main')
    }

    def "FR11: a manual stamp reads no tenure book and carries no epoch"() {
        given: 'a book that must not be asked'
        def book = Mock(ClaimEpochSource)

        when:
        def stamp = RunOwnership.of(OwnershipMode.MANUAL, 'proj-1', StampFixture.INSTANCE, 'run', book)
                .stampFor(BOX, ObjectRole.SEED_HELPER)

        then:
        0 * book._
        stamp.ownership() == new ObjectOwnership(OwnershipMode.MANUAL, 'proj-1')
        stamp.role() == ObjectRole.SEED_HELPER
        stamp.instance() == StampFixture.INSTANCE
        stamp.epoch().isEmpty()
    }

    def "the run's mode is the mode it was built with: #mode"() {
        expect:
        RunOwnership.of(mode, 'proj-1', StampFixture.INSTANCE, 'T-1', StampFixture.HELD).mode() == mode

        where:
        mode << OwnershipMode.values()
    }

    def "a blank project identity is refused when the ownership is built, before any creation: '#projectId'"() {
        when:
        RunOwnership.of(OwnershipMode.TRACKED, projectId, StampFixture.INSTANCE, 'T-1', StampFixture.HELD)

        then:
        thrown(IllegalArgumentException)

        where:
        projectId << ['', '  ']
    }

    def "the readiness probe's stamp is the probe role and the instance under the fixed helper key, with no epoch"() {
        when:
        def stamp = BoxStamp.readinessProbe('proj-1', StampFixture.INSTANCE)

        then:
        stamp.environmentKey() == DockerImageReadiness.HELPER_KEY
        stamp.ownership() == new ObjectOwnership(OwnershipMode.TRACKED, 'proj-1')
        stamp.role() == ObjectRole.PROBE
        stamp.instance() == StampFixture.INSTANCE
        stamp.epoch().isEmpty()
    }

    def "the unrecognized role is never stamped"() {
        when:
        StampFixture.tracked().stampFor(BOX, ObjectRole.UNRECOGNIZED)

        then:
        thrown(RuntimeException)
    }

    // FR9, D12, D20 of harden-verification-integrity (task 2.3): a run reaches an existing box only
    // by the labels its stamp carries — every box of the key in its project, whichever run made it
    def "FR9: a run asks for the key's boxes in its project, whoever created them"() {
        given:
        def ownership = StampFixture.of(mode, 'proj-1')

        expect:
        ownership.boxesOf('k1-v').environmentKey() == 'k1-v'
        ownership.boxesOf('k1-v').projectId() == 'proj-1'

        where:
        mode << OwnershipMode.values()
    }
}
