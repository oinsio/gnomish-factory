package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdictCategory
import java.time.Duration

/**
 * Design D18 of fix-egress-denial-channel (FR17, NFR-R4; task 8.8): an unowned guard whose
 * environment key names a main box container the pass listed is the guard of a kept box. It is
 * stopped if running and otherwise kept, never disposed on sight nor by its own age, so the aged
 * reaper removes it with its box's key triple after reading it (task 8.6). A guard whose key names
 * no listed main box — a check box's guard, crash residue — is still disposed at once. The keys
 * are the one set {@link SandboxLifecycleSweep} builds from its container listing.
 */
class SandboxLifecycleKeptGuardDecisionSpec extends SandboxLifecycleDecisionSpecBase {

    static final Set<String> BOX_K1 = Set.of('k1')

    // Scenario: sandbox/sandbox-lifecycle / A kept box's guard is aged with its box
    def "FR17: an unowned running guard of a listed main box is stopped, never removed"() {
        when:
        decision.decideContainer(obj('gnomish-guard-k1-a1'), cls('k1', ObjectRole.GUARD, OwnershipMode.TRACKED),
                running(), UNOWNED, NOW, THRESHOLDS, BOX_K1)

        then:
        docker.runs == [
            DockerCommands.stop('gnomish-guard-k1-a1')
        ]
        0 * disposal.disposeEach(_)
        verdicts*.category() == [
            SweepVerdictCategory.STOPPED_ORPHAN
        ]
        verdicts[0].reason() == 'unowned running guard of a kept box'
    }

    // Scenario: sandbox/sandbox-lifecycle / A kept box's guard is aged with its box
    def "FR17: an unowned stopped guard of a listed main box is kept whatever its age (#what)"() {
        when:
        decision.decideContainer(obj('gnomish-guard-k1-a1'), cls('k1', ObjectRole.GUARD, OwnershipMode.TRACKED),
                timing, UNOWNED, NOW, THRESHOLDS, BOX_K1)

        then: 'nothing is acted on: the aged reaper removes it with the key triple of its box'
        docker.runs.isEmpty()
        0 * disposal.disposeEach(_)
        verdicts*.category() == [
            SweepVerdictCategory.KEPT_UNDER_THRESHOLD
        ]
        verdicts[0].reason() == 'unowned stopped guard, kept with its box'
        verdicts[0].age() == age

        where:
        what | timing || age
        'stopped past the reap age' | stopped(OLD, NOW - REAP - Duration.ofDays(1)) || REAP + Duration.ofDays(1)
        'no finish reported' | new ObjectTiming(false, NOW - Duration.ofDays(9), null, null) || Duration.ofDays(9)
    }

    // Scenario: sandbox/sandbox-lifecycle / Unowned guard removed at once
    def "FR17: an unowned guard whose key names no listed main box is disposed on sight (#what)"() {
        when:
        decision.decideContainer(obj(name), cls(key, ObjectRole.GUARD, OwnershipMode.TRACKED, 'k1'),
                stopped(OLD, NOW - Duration.ofHours(1)), UNOWNED, NOW, THRESHOLDS, boxes)

        then:
        docker.runs.contains(DockerCommands.removeContainer(name))
        verdicts*.category() == [
            SweepVerdictCategory.DISPOSED_RECONSTRUCTIBLE
        ]

        where:
        what | name | key | boxes
        'no main box listed' | 'gnomish-guard-k1-a1' | 'k1' | NO_BOXES
        'another key listed' | 'gnomish-guard-k1-a1' | 'k1' | Set.of('k2')
        "a judge box's guard of a kept box" | 'gnomish-guard-k1-j-a1' | 'k1-j' | BOX_K1
    }

    def "FR17: a role other than the guard is disposed on sight even when its key names a listed main box"() {
        when:
        decision.decideContainer(obj('gnomish-seed-k1'), cls('k1', ObjectRole.SEED_HELPER, OwnershipMode.TRACKED),
                running(), UNOWNED, NOW, THRESHOLDS, BOX_K1)

        then:
        docker.runs.contains(DockerCommands.removeContainer('gnomish-seed-k1'))
        verdicts*.category() == [
            SweepVerdictCategory.DISPOSED_RECONSTRUCTIBLE
        ]
    }

    def "an unstamped stopped guard of a listed main box keeps its own age policy"() {
        when:
        decision.decideContainer(obj('gnomish-guard-k1-a1'),
                new SandboxLifecycleClassification('k1', 'k1', ObjectRole.GUARD, OwnershipMode.TRACKED, null, null),
                stopped(OLD, OLD), UNOWNED, NOW, THRESHOLDS, BOX_K1)

        then:
        verdicts*.category() == [
            SweepVerdictCategory.DISPOSED_AGED
        ]
    }
}
