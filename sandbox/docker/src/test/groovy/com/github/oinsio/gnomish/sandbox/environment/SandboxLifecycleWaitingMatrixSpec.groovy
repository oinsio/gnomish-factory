package com.github.oinsio.gnomish.sandbox.environment

import static com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdictCategory.CHECKED_ALIVE
import static com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdictCategory.DISPOSED_AGED
import static com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdictCategory.KEPT_UNDER_THRESHOLD
import static com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdictCategory.STOPPED_ORPHAN
import static com.github.oinsio.gnomish.sandbox.environment.ObjectKind.CONTAINER
import static com.github.oinsio.gnomish.sandbox.environment.ObjectKind.NETWORK
import static com.github.oinsio.gnomish.sandbox.environment.ObjectKind.VOLUME

import com.github.oinsio.gnomish.app.sandboxlifecycle.OwnershipFixture
import java.time.Duration

/**
 * The sweep matrix over the two verdicts that leave an object neither owned nor unowned (task 3.3
 * of harden-verification-integrity; ADR 0021 rows 3 and 6): the objects of a task awaiting a human
 * are neither aged nor disposed, whoever stamped them, and only a container of theirs still running
 * under no live tenure is stopped; an unstamped object is never stopped or disposed by ownership
 * and is left to the retention age. Each row runs one whole pass of {@link SandboxLifecycleSweep}.
 *
 * <p>FR12, NFR-R5, D13, D15 of harden-verification-integrity.
 */
class SandboxLifecycleWaitingMatrixSpec extends SandboxLifecycleMatrixSpecBase {

    static final def WAITING = [
        OwnershipFixture.awaitingHuman('k1')
    ]
    /** This instance, whose park ended the tenure its objects are stamped with. */
    static final def OWN_PARK = OwnershipFixture.holding([:], WAITING)
    /** Another instance's sweep over this instance's objects. */
    static final def SIBLING = OwnershipFixture.asOther(WAITING)
    /** A live tenure of the stamped epoch still holds the task: row 2 decides before row 6. */
    static final def HELD_WAITING = OwnershipFixture.holding([k1: EPOCH], WAITING)

    // Scenario: sandbox/sandbox-lifecycle / A task awaiting a human is not judged
    // Scenario: sandbox/sandbox-lifecycle / This instance's kept box of a waiting task is not unowned
    // Scenario: sandbox/sandbox-lifecycle / Kept environment survives the human turnaround
    def "NFR-R5: the #what of a waiting task, judged by #judge, is #outcome"() {
        when:
        pass([object], ownership)

        then:
        verdicts*.category() == [category]
        acts() == expectedActs
        disposedKeys.isEmpty()

        where:
        what | object | judge | ownership | category | expectedActs
        'kept round box' | stamped('gnomish-box-k1', CONTAINER, 'main', 'k1', down(OLD)) | 'this instance' | OWN_PARK | CHECKED_ALIVE | []
        'kept round box' | stamped('gnomish-box-k1', CONTAINER, 'main', 'k1', down(OLD)) | 'a sibling' | SIBLING | CHECKED_ALIVE | []
        'round box three days old' | stamped('gnomish-box-k1', CONTAINER, 'main', 'k1', down(NOW - Duration.ofDays(3))) | 'this instance' | OWN_PARK | CHECKED_ALIVE | []
        'running round box' | stamped('gnomish-box-k1', CONTAINER, 'main', 'k1', up()) | 'this instance' | OWN_PARK | STOPPED_ORPHAN | [
            DockerCommands.stop('gnomish-box-k1')
        ]
        'running round box' | others('gnomish-box-k1', CONTAINER, 'main', 'k1', up()) | 'this instance' | OWN_PARK | STOPPED_ORPHAN | [
            DockerCommands.stop('gnomish-box-k1')
        ]
        'running round box' | stamped('gnomish-box-k1', CONTAINER, 'main', 'k1', up()) | 'its live tenure' | HELD_WAITING | CHECKED_ALIVE | []
        'running guard' | stamped('gnomish-guard-k1', CONTAINER, 'guard', 'k1', up()) | 'a sibling' | SIBLING | STOPPED_ORPHAN | [
            DockerCommands.stop('gnomish-guard-k1')
        ]
        'stopped guard' | stamped('gnomish-guard-k1', CONTAINER, 'guard', 'k1', down(OLD)) | 'this instance' | OWN_PARK | CHECKED_ALIVE | []
        'stopped judge box' | stamped('gnomish-box-k1-j', CONTAINER, 'judge', 'k1-j', down(OLD)) | 'this instance' | OWN_PARK | CHECKED_ALIVE | []
        'running salvage helper' | others('gnomish-salvage-k1', CONTAINER, 'salvage-helper', 'k1', up()) | 'a sibling' | SIBLING | STOPPED_ORPHAN | [
            DockerCommands.stop('gnomish-salvage-k1')
        ]
        'container-less volume' | stamped('gnomish-vol-k1', VOLUME, 'main', 'k1', [:]) | 'this instance' | OWN_PARK | CHECKED_ALIVE | []
        'container-less network' | others('gnomish-net-k1', NETWORK, 'main', 'k1', [:]) | 'a sibling' | SIBLING | CHECKED_ALIVE | []

        outcome = category.name().toLowerCase()
    }

    // Scenario: sandbox/sandbox-lifecycle / A kept box of a task awaiting a human is not aged
    def "NFR-R5: a kept box is not aged while its task waits, and is aged from its stop once it has left"() {
        given: 'a box stopped three days ago, its task waiting far longer than the retention age'
        def stoppedAt = NOW - Duration.ofDays(3)
        def box = stamped('gnomish-box-k1', CONTAINER, 'main', 'k1', down(stoppedAt))

        when: 'one pass while the task waits, one after it was answered and settled'
        pass([box], OWN_PARK)
        pass([box], OwnershipFixture.holding())

        then:
        verdicts*.category() == [
            CHECKED_ALIVE,
            KEPT_UNDER_THRESHOLD
        ]
        verdicts[1].age() == Duration.between(stoppedAt, NOW)
        acts().isEmpty()
        disposedKeys.isEmpty()
    }

    // Scenario: sandbox/sandbox-lifecycle / An unstamped object is left to its age
    def "FR12: an unstamped #what is #outcome"() {
        when:
        pass([object], OwnershipFixture.holding())

        then:
        verdicts*.category() == [category]
        acts() == expectedActs
        disposedKeys == keys

        where:
        what | object | category | expectedActs | keys
        'running round box' | unstamped('gnomish-box-k1', CONTAINER, 'main', 'k1', up()) | CHECKED_ALIVE | [] | []
        'running guard' | unstamped('gnomish-guard-k1', CONTAINER, 'guard', 'k1', up()) | CHECKED_ALIVE | [] | []
        'running judge box' | unstamped('gnomish-box-k1-j', CONTAINER, 'judge', 'k1-j', up()) | CHECKED_ALIVE | [] | []
        'recently stopped box' | unstamped('gnomish-box-k1', CONTAINER, 'main', 'k1', down(RECENT)) | KEPT_UNDER_THRESHOLD | [] | []
        'recently stopped guard' | unstamped('gnomish-guard-k1', CONTAINER, 'guard', 'k1', down(RECENT)) | KEPT_UNDER_THRESHOLD | [] | []
        'box stopped past the age' | unstamped('gnomish-box-k1', CONTAINER, 'main', 'k1', down(OLD)) | DISPOSED_AGED | [] | ['k1']
        'guard past the age' | unstamped('gnomish-guard-k1', CONTAINER, 'guard', 'k1', down(OLD)) | DISPOSED_AGED | [
            DockerCommands.removeContainer('gnomish-guard-k1')
        ] | []
        'remnant past the age' | unstamped('gnomish-vol-k1', VOLUME, 'main', 'k1', [:]) | DISPOSED_AGED | [] | ['k1']

        outcome = category.name().toLowerCase()
    }
}
