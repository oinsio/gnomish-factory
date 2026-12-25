package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.app.sandboxlifecycle.OwnershipFixture
import com.github.oinsio.gnomish.app.sandboxlifecycle.OwnershipVerdict
import com.github.oinsio.gnomish.app.sandboxlifecycle.SkippedVerdictSource
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdictCategory

/**
 * FR12, NFR-R5, design D15 of harden-verification-integrity (task 3.2): what the decision matrix does
 * with the two ownership verdicts that leave an object neither owned nor unowned — its task awaits a
 * human (row 6), or it carries no stamp (row 3) — and with a failed listing (row 5). The verdict
 * itself is the production {@code BoxOwnership}'s, over a book holding no tenure of {@code k1}.
 */
class SandboxLifecycleOwnershipDecisionSpec extends SandboxLifecycleDecisionSpecBase {

    static final def WAITING = OwnershipFixture.holding([:], [
        OwnershipFixture.awaitingHuman('k1')
    ]).afterListing(MIN_AGE)

    def "D15 row 6: a container of a waiting task still running under no live tenure is stopped"() {
        when:
        decision.decideContainer(obj('gnomish-box-k1'), cls('k1', ObjectRole.MAIN_BOX, OwnershipMode.TRACKED), running(), WAITING, NOW, THRESHOLDS, NO_BOXES)

        then:
        verdicts*.category() == [
            SweepVerdictCategory.STOPPED_ORPHAN
        ]
        verdicts[0].reason() == 'task awaits a human, running under no live tenure'
        docker.runs.any { it.contains('stop') }
        0 * disposal.disposeEach(_)
    }

    def "D15 row 6: a stopped box of a waiting task is not aged, however old"() {
        when:
        decision.decideContainer(obj('gnomish-box-k1'), cls('k1', ObjectRole.MAIN_BOX, OwnershipMode.TRACKED), stopped(OLD, OLD), WAITING, NOW, THRESHOLDS, NO_BOXES)

        then:
        verdicts*.category() == [
            SweepVerdictCategory.CHECKED_ALIVE
        ]
        verdicts[0].reason() == OwnershipVerdict.AWAITING_HUMAN.reason()
        docker.runs.isEmpty()
        0 * disposal.disposeEach(_)
    }

    def "D15 row 6: a remnant of a waiting task is not aged, however old"() {
        when:
        decision.decideRemnant(volume('gnomish-vol-k1'), cls('k1', ObjectRole.MAIN_BOX, OwnershipMode.TRACKED), OLD, WAITING, NOW, THRESHOLDS)

        then:
        verdicts*.category() == [
            SweepVerdictCategory.CHECKED_ALIVE
        ]
        verdicts[0].reason() == OwnershipVerdict.AWAITING_HUMAN.reason()
        docker.runs.isEmpty()
        0 * disposal.disposeEach(_)
    }

    def "D15 row 3: a running unstamped container is never stopped by ownership"() {
        when:
        decision.decideContainer(obj('gnomish-box-k1'), unstamped('k1'), running(), UNOWNED, NOW, THRESHOLDS, NO_BOXES)

        then:
        verdicts*.category() == [
            SweepVerdictCategory.CHECKED_ALIVE
        ]
        verdicts[0].reason() == OwnershipVerdict.UNSTAMPED.reason()
        docker.runs.isEmpty()
    }

    def "D15 row 3: a stopped unstamped container and an unstamped remnant are left to the retention age"() {
        when: 'within the retention age'
        decision.decideContainer(obj('gnomish-box-k1'), unstamped('k1'), stopped(OLD, NOW - REAP.dividedBy(2)), UNOWNED, NOW, THRESHOLDS, NO_BOXES)
        decision.decideRemnant(volume('gnomish-vol-k1'), unstamped('k1'), NOW - REAP.dividedBy(2), UNOWNED, NOW, THRESHOLDS)

        then:
        verdicts*.category() == [
            SweepVerdictCategory.KEPT_UNDER_THRESHOLD,
            SweepVerdictCategory.KEPT_UNDER_THRESHOLD
        ]
        verdicts*.reason() == [
            'unstamped stopped',
            'unstamped remnant'
        ]
        0 * disposal.disposeEach(_)
    }

    def "D15 row 5: a failed listing leaves a tracked remnant unjudged, naming the tracker"() {
        when:
        decision.decideRemnant(volume('gnomish-vol-k1'), cls('k1', ObjectRole.MAIN_BOX, OwnershipMode.TRACKED), OLD, NO_VERDICT, NOW, THRESHOLDS)

        then:
        verdicts*.category() == [
            SweepVerdictCategory.SKIPPED_NO_VERDICT
        ]
        verdicts[0].skipSource() == SkippedVerdictSource.TRACKER
        verdicts[0].reason() == OwnershipVerdict.NO_LISTING.reason()
    }

    def "FR7: a manual object exactly at the minimum age proceeds, one nanosecond under does not"() {
        when:
        decision.decideRemnant(volume('gnomish-vol-m1'), cls('m1', ObjectRole.MAIN_BOX, OwnershipMode.MANUAL), NOW - MIN_AGE, NO_VERDICT, NOW, THRESHOLDS)
        decision.decideRemnant(volume('gnomish-vol-m1'), cls('m1', ObjectRole.MAIN_BOX, OwnershipMode.MANUAL), (NOW - MIN_AGE).plusNanos(1), NO_VERDICT, NOW, THRESHOLDS)

        then:
        verdicts*.reason() == [
            'manual remnant',
            OwnershipVerdict.YOUNG.reason()
        ]
        verdicts*.category() == [
            SweepVerdictCategory.KEPT_UNDER_THRESHOLD,
            SweepVerdictCategory.CHECKED_ALIVE
        ]
    }

    private static SandboxLifecycleClassification unstamped(String key) {
        new SandboxLifecycleClassification(key, key, ObjectRole.MAIN_BOX, OwnershipMode.TRACKED, null, null)
    }
}
