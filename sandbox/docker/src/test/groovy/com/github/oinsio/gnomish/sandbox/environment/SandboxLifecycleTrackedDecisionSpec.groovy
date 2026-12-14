package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.app.sandboxlifecycle.OwnershipVerdict
import com.github.oinsio.gnomish.app.sandboxlifecycle.SkippedVerdictSource
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdictCategory
import java.time.Duration

/**
 * `sandbox-lifecycle` "Sweep decision matrix": the tracked-mode rows, driven directly against
 * {@link SandboxLifecycleDecision} with hand-built inputs — the data-driven table task 3.2
 * requires. Manual-mode rows live in {@link SandboxLifecycleManualDecisionSpec}, container-less
 * remnants in {@link SandboxLifecycleRemnantDecisionSpec}, and every threshold boundary in {@link
 * SandboxLifecycleDecisionBoundarySpec}.
 *
 * <p>FR4, FR5, FR9, NFR-S2, M4 of add-serve-sandbox-lifecycle.
 */
class SandboxLifecycleTrackedDecisionSpec extends SandboxLifecycleDecisionSpecBase {

    // Scenario: sandbox/sandbox-lifecycle / Concurrent launch survives a sweep tick
    def "an object under the minimum age is untouched regardless of ownership or role"() {
        given:
        def justBorn = NOW - Duration.ofSeconds(1)

        when:
        decision.decideContainer(
                obj(),
                cls('unowned', ObjectRole.MAIN_BOX, OwnershipMode.TRACKED),
                running(justBorn, justBorn),
                NO_VERDICT,
                NOW,
                THRESHOLDS, NO_BOXES)

        then:
        verdicts[0].category() == SweepVerdictCategory.CHECKED_ALIVE
        verdicts[0].reason() == 'under minimum object age'
        docker.runs.isEmpty()
        0 * disposal.dispose(_)
    }

    // Scenario: sandbox/sandbox-lifecycle / Freshly claimed task is protected
    // Scenario: sandbox/sandbox-lifecycle / An alive object is untouched in any role and state
    // Scenario: sandbox/sandbox-lifecycle / A seed helper of a live tenure is owned
    // FR12, D15 of harden-verification-integrity: every object here is past the minimum age, so row 1
    //     does not protect it; its live tenure does (row 2) — the seed helper included, by its task and
    //     epoch labels, with no case of its own.
    def "tracked alive by fresh claim is untouched, for any role"() {
        when:
        decision.decideContainer(obj(), cls('alive', role, OwnershipMode.TRACKED), running(), LIVE, NOW, THRESHOLDS, NO_BOXES)

        then:
        verdicts[0].category() == SweepVerdictCategory.CHECKED_ALIVE
        verdicts[0].reason() == OwnershipVerdict.OWNED_BY_TENURE.reason()
        docker.runs.isEmpty()

        where:
        role << [
            ObjectRole.MAIN_BOX,
            ObjectRole.GUARD,
            ObjectRole.JUDGE,
            ObjectRole.VERIFICATION,
            ObjectRole.SEED_HELPER,
            ObjectRole.UNRECOGNIZED
        ]
    }

    // Scenario: cli/manual-run / Trackerless run touches no tracked object
    // Scenario: sandbox/sandbox-lifecycle / Tracker outage removes nothing
    def "an absent liveness verdict skips every tracked object with no-verdict, for any role"() {
        when:
        decision.decideContainer(obj(), cls('x', role, OwnershipMode.TRACKED), running(), NO_VERDICT, NOW, THRESHOLDS, NO_BOXES)

        then:
        verdicts[0].category() == SweepVerdictCategory.SKIPPED_NO_VERDICT
        verdicts[0].skipSource() == SkippedVerdictSource.TRACKER
        docker.runs.isEmpty()
        0 * disposal.dispose(_)

        where:
        role << [
            ObjectRole.MAIN_BOX,
            ObjectRole.GUARD,
            ObjectRole.JUDGE,
            ObjectRole.VERIFICATION,
            ObjectRole.SEED_HELPER,
            ObjectRole.UNRECOGNIZED
        ]
    }

    // Scenario: sandbox/sandbox-lifecycle / Abandoned running box is stopped, not destroyed
    def "unowned running main box is stopped, never disposed"() {
        when:
        decision.decideContainer(
                obj('gnomish-box-x'), cls('x', ObjectRole.MAIN_BOX, OwnershipMode.TRACKED), running(), UNOWNED, NOW,
                THRESHOLDS, NO_BOXES)

        then:
        verdicts[0].category() == SweepVerdictCategory.STOPPED_ORPHAN
        docker.runs == [
            DockerCommands.stop('gnomish-box-x')
        ]
        0 * disposal.dispose(_)
    }

    // Scenario: sandbox/sandbox-lifecycle / An unowned stopped main box is left to the aged reaper
    // Scenario: sandbox/sandbox-lifecycle / Kept environment survives the human turnaround
    // Scenario: sandbox/sandbox-lifecycle / Forgotten kept environment is reaped
    def "unowned stopped main box is kept under threshold, then disposed past it"() {
        when:
        decision.decideContainer(
                obj('gnomish-box-x'),
                cls('x', ObjectRole.MAIN_BOX, OwnershipMode.TRACKED),
                stopped(OLD, NOW - Duration.ofDays(finishedAgeDays)),
                UNOWNED,
                NOW,
                THRESHOLDS, NO_BOXES)

        then:
        verdicts[0].category() == expectedCategory

        where:
        finishedAgeDays | expectedCategory
        1 | SweepVerdictCategory.KEPT_UNDER_THRESHOLD
        8 | SweepVerdictCategory.DISPOSED_AGED
    }

    // Scenario: sandbox/sandbox-lifecycle / Unowned guard removed at once
    // Scenario: sandbox/sandbox-lifecycle / Unowned judge box removed at once
    // Scenario: sandbox/sandbox-lifecycle / Orphaned seed helper removed at once
    def "an unowned guard/judge/verification/seed-helper object is disposed on sight, never kept"() {
        when:
        decision.decideContainer(obj('n'), cls('x', role, OwnershipMode.TRACKED), running(), UNOWNED, NOW, THRESHOLDS, NO_BOXES)

        then:
        verdicts[0].category() == SweepVerdictCategory.DISPOSED_RECONSTRUCTIBLE

        where:
        role << [
            ObjectRole.GUARD,
            ObjectRole.JUDGE,
            ObjectRole.VERIFICATION,
            ObjectRole.SEED_HELPER
        ]
    }

    // Scenario: sandbox/sandbox-lifecycle / Orphaned seed helper removed at once
    def "disposing a guard or seed helper removes only that named container, never the bundled key"() {
        when:
        decision.decideContainer(
                obj('gnomish-guard-x'), cls('x', role, OwnershipMode.TRACKED), running(), UNOWNED, NOW, THRESHOLDS, NO_BOXES)

        then:
        docker.runs == [
            DockerCommands.removeContainer('gnomish-guard-x')
        ]
        0 * disposal.dispose(_)

        where:
        role << [
            ObjectRole.GUARD,
            ObjectRole.SEED_HELPER
        ]
    }

    // Scenario: sandbox/sandbox-lifecycle / Unowned judge box removed at once
    def "disposing a judge or verification object disposes its own exclusive key triple"() {
        when:
        decision.decideContainer(
                obj('gnomish-box-base-j'), cls('base-j', role, OwnershipMode.TRACKED, 'base'), running(), UNOWNED, NOW,
                THRESHOLDS, NO_BOXES)

        then:
        1 * disposal.dispose('base-j')

        and: 'the guard read of the key lists its boxes first (design D17 of fix-egress-denial-channel)'
        docker.runs == ObjectKind.values().collect {
            DockerLifecycleCommands.listStamped(it, new StampSelector('base-j', null))
        } + [
            DockerLifecycleCommands.inspectExists(ObjectKind.CONTAINER, 'gnomish-box-base-j')
        ]

        where:
        role << [
            ObjectRole.JUDGE,
            ObjectRole.VERIFICATION
        ]
    }

    // Scenario: sandbox/sandbox-lifecycle / Unrecognized object falls back safely
    def "an unrecognized role is stopped if running, then aged-reaped once stopped"() {
        when: 'running'
        decision.decideContainer(
                obj('mystery'), cls('x', ObjectRole.UNRECOGNIZED, OwnershipMode.TRACKED), running(), UNOWNED, NOW,
                THRESHOLDS, NO_BOXES)

        then:
        verdicts[0].category() == SweepVerdictCategory.STOPPED_ORPHAN
        docker.runs == [
            DockerCommands.stop('mystery')
        ]

        when: 'stopped, past the reap threshold'
        decision.decideContainer(
                obj('mystery'), cls('x', ObjectRole.UNRECOGNIZED, OwnershipMode.TRACKED), stopped(OLD, OLD), UNOWNED,
                NOW, THRESHOLDS, NO_BOXES)

        then:
        verdicts[1].category() == SweepVerdictCategory.DISPOSED_AGED
    }

    def "the verdict carries the object's own role label, distinguishing every role"() {
        when:
        decision.decideContainer(obj(), cls('alive', role, OwnershipMode.TRACKED), running(), LIVE, NOW, THRESHOLDS, NO_BOXES)

        then:
        verdicts[0].role() == label

        where:
        role | label
        ObjectRole.MAIN_BOX | 'main-box'
        ObjectRole.GUARD | 'guard'
        ObjectRole.JUDGE | 'judge'
        ObjectRole.VERIFICATION | 'verification'
        ObjectRole.SEED_HELPER | 'seed-helper'
        ObjectRole.UNRECOGNIZED | 'unrecognized'
    }
}
