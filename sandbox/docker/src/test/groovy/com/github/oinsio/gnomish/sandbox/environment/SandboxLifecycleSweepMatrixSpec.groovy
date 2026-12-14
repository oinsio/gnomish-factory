package com.github.oinsio.gnomish.sandbox.environment

import static com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdictCategory.CHECKED_ALIVE
import static com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdictCategory.DISPOSED_AGED
import static com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdictCategory.DISPOSED_RECONSTRUCTIBLE
import static com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdictCategory.KEPT_UNDER_THRESHOLD
import static com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdictCategory.STOPPED_ORPHAN
import static com.github.oinsio.gnomish.sandbox.environment.ObjectKind.CONTAINER
import static com.github.oinsio.gnomish.sandbox.environment.ObjectKind.VOLUME

import com.github.oinsio.gnomish.app.sandboxlifecycle.OwnershipFixture

/**
 * The sweep matrix over the ownership verdict, owned and unowned (task 3.3 of
 * harden-verification-integrity; ADR 0021, "What the sweep may judge"): an unowned running round
 * box is stopped and a stopped one kept; the guard, the judge and verification boxes and the three
 * helpers — seed helper, salvage helper, probe with the volume it mounted for itself — are disposed
 * at once, but for the guard of a listed round box, which is stopped or kept and leaves with the
 * box's key triple (design D18 of fix-egress-denial-channel); an owned object, the stopped round box awaiting its verdict included, is untouched. Each
 * row runs one whole pass of {@link SandboxLifecycleSweep}.
 *
 * <p>FR12, D13, D14, D15 of harden-verification-integrity.
 */
class SandboxLifecycleSweepMatrixSpec extends SandboxLifecycleMatrixSpecBase {

    /** This instance, no tenure held, the task not listed: every stamp of its is a leftover (row 8). */
    static final def LEFTOVER = OwnershipFixture.holding()
    /** Another instance's stamps, the task listed with no claim (row 10). */
    static final def SETTLED = OwnershipFixture.asOther([])
    /** This instance holding the tenure of {@code k1} under the stamped epoch (row 2). */
    static final def HELD = OwnershipFixture.holding([k1: EPOCH])

    // Scenario: sandbox/sandbox-lifecycle / Abandoned running box is stopped, not destroyed
    // Scenario: sandbox/sandbox-lifecycle / An unowned stopped main box is left to the aged reaper
    // Scenario: sandbox/sandbox-lifecycle / Unowned guard removed at once
    // Scenario: sandbox/sandbox-lifecycle / A kept box's guard is aged with its box
    // Scenario: sandbox/sandbox-lifecycle / Unowned judge box removed at once
    // Scenario: sandbox/sandbox-lifecycle / Orphaned seed helper removed at once
    // Scenario: sandbox/sandbox-lifecycle / An unowned salvage helper or probe is removed at once
    // Scenario: sandbox/sandbox-lifecycle / A leftover of this instance is unowned
    // Scenario: sandbox/sandbox-lifecycle / A replaced or absent claim leaves the object unowned
    // Scenario: sandbox/sandbox-lifecycle / Crash residue converges through the same policy
    def "FR12: unowned #what is #outcome"() {
        when:
        pass(objects, ownership)

        then:
        verdicts*.category() == categories
        acts() == expectedActs
        disposedKeys == keys

        where:
        what | objects | ownership | categories | expectedActs | keys
        'running round box' | [
            stamped('gnomish-box-k1', CONTAINER, 'main', 'k1', up())
        ] | LEFTOVER | [STOPPED_ORPHAN] | [
            DockerCommands.stop('gnomish-box-k1')
        ] | []
        'running round box of another' | [
            others('gnomish-box-k1', CONTAINER, 'main', 'k1', up())
        ] | SETTLED | [STOPPED_ORPHAN] | [
            DockerCommands.stop('gnomish-box-k1')
        ] | []
        'stopped round box' | [
            stamped('gnomish-box-k1', CONTAINER, 'main', 'k1', down(RECENT))
        ] | LEFTOVER | [KEPT_UNDER_THRESHOLD] | [] | []
        'stopped round box of another' | [
            others('gnomish-box-k1', CONTAINER, 'main', 'k1', down(RECENT))
        ] | SETTLED | [KEPT_UNDER_THRESHOLD] | [] | []
        'guard' | [
            stamped('gnomish-guard-k1', CONTAINER, 'guard', 'k1', up())
        ] | LEFTOVER | [DISPOSED_RECONSTRUCTIBLE] | [
            DockerCommands.removeContainer('gnomish-guard-k1')
        ] | []
        'running kept box with its guard' | [
            stamped('gnomish-box-k1', CONTAINER, 'main', 'k1', up()),
            stamped('gnomish-guard-k1', CONTAINER, 'guard', 'k1', up())
        ] | LEFTOVER | [
            STOPPED_ORPHAN,
            STOPPED_ORPHAN
        ] | [
            DockerCommands.stop('gnomish-box-k1'),
            DockerCommands.stop('gnomish-guard-k1')
        ] | []
        'aged kept box with its stopped guard' | [
            stamped('gnomish-box-k1', CONTAINER, 'main', 'k1', down(OLD)),
            stamped('gnomish-guard-k1', CONTAINER, 'guard', 'k1', down(OLD))
        ] | LEFTOVER | [
            DISPOSED_AGED,
            KEPT_UNDER_THRESHOLD
        ] | [] | ['k1']
        'judge box' | [
            stamped('gnomish-box-k1-j', CONTAINER, 'judge', 'k1-j', up())
        ] | LEFTOVER | [DISPOSED_RECONSTRUCTIBLE] | [] | ['k1-j']
        'verification box' | [
            others('gnomish-box-k1-v', CONTAINER, 'verification', 'k1-v', down(RECENT))
        ] | SETTLED | [DISPOSED_RECONSTRUCTIBLE] | [] | ['k1-v']
        'seed helper' | [
            stamped('eager_turing', CONTAINER, 'seed-helper', 'k1', up())
        ] | LEFTOVER | [DISPOSED_RECONSTRUCTIBLE] | [
            DockerCommands.removeContainer('eager_turing')
        ] | []
        'salvage helper' | [
            stamped('gnomish-salvage-k1', CONTAINER, 'salvage-helper', 'k1', up())
        ] | LEFTOVER | [DISPOSED_RECONSTRUCTIBLE] | [
            DockerCommands.removeContainer('gnomish-salvage-k1')
        ] | []
        'probe with its own volume' | [
            probe('brave_curie', CONTAINER),
            probe('3f9a', VOLUME)
        ] | LEFTOVER | [
            DISPOSED_RECONSTRUCTIBLE,
            DISPOSED_RECONSTRUCTIBLE
        ] | [
            DockerCommands.removeContainer('brave_curie'),
            DockerCommands.removeVolume('3f9a')
        ] | []
        'probe of an ended tenure' | [
            stamped('brave_curie', CONTAINER, 'probe', 'k2', up())
        ] | HELD | [DISPOSED_RECONSTRUCTIBLE] | [
            DockerCommands.removeContainer('brave_curie')
        ] | []
        'container-less round box volume' | [
            stamped('gnomish-vol-k1', VOLUME, 'main', 'k1', [:])
        ] | LEFTOVER | [DISPOSED_AGED] | [] | ['k1']

        outcome = categories.collect { it.name().toLowerCase() }.join(' + ')
    }

    // Scenario: sandbox/sandbox-lifecycle / A round box waiting for its verdict is untouched
    // Scenario: sandbox/sandbox-lifecycle / An alive object is untouched in any role and state
    def "FR12: an owned #what is untouched, whatever its age"() {
        when:
        pass([object], HELD)

        then:
        verdicts*.category() == [CHECKED_ALIVE]
        acts().isEmpty()
        disposedKeys.isEmpty()

        where:
        what | object
        'round box stopped while verified' | stamped('gnomish-box-k1', CONTAINER, 'main', 'k1', down(OLD))
        'running round box' | stamped('gnomish-box-k1', CONTAINER, 'main', 'k1', up())
        'guard' | stamped('gnomish-guard-k1', CONTAINER, 'guard', 'k1', up())
        'judge box' | stamped('gnomish-box-k1-j', CONTAINER, 'judge', 'k1-j', up())
        'verification box' | stamped('gnomish-box-k1-v', CONTAINER, 'verification', 'k1-v', down(OLD))
        'seed helper' | stamped('eager_turing', CONTAINER, 'seed-helper', 'k1', up())
        'salvage helper' | stamped('gnomish-salvage-k1', CONTAINER, 'salvage-helper', 'k1', up())
        'probe asked for the box' | stamped('brave_curie', CONTAINER, 'probe', 'k1', up())
        'container-less volume of the round box' | stamped('gnomish-vol-k1', VOLUME, 'main', 'k1', [:])
    }
}
