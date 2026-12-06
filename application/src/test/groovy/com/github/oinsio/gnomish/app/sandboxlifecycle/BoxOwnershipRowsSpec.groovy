package com.github.oinsio.gnomish.app.sandboxlifecycle

import static com.github.oinsio.gnomish.app.sandboxlifecycle.OwnershipFixture.OTHER
import static com.github.oinsio.gnomish.app.sandboxlifecycle.OwnershipFixture.THIS
import static com.github.oinsio.gnomish.app.sandboxlifecycle.OwnershipFixture.awaitingHuman
import static com.github.oinsio.gnomish.app.sandboxlifecycle.OwnershipFixture.claimPending
import static com.github.oinsio.gnomish.app.sandboxlifecycle.OwnershipFixture.claimed

import com.github.oinsio.gnomish.app.port.tracker.BoundaryKind
import com.github.oinsio.gnomish.app.port.tracker.OpenTask
import com.github.oinsio.gnomish.app.port.tracker.StateLabels
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TrackerFacts
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import spock.lang.Specification

/**
 * FR12, NFR-R3, design D15 and D18 of harden-verification-integrity (task 3.2): the ten rows of ADR
 * 0021's verdict table ("What the sweep may judge"), in the table's order, the first matching row
 * deciding — each row, and each adjacent pair that could collide. The objects are judged by the
 * production {@link BoxOwnership} over a real tenure book holding {@code t1}'s tenure under epoch 7.
 */
class BoxOwnershipRowsSpec extends Specification {

    static final Duration MIN_AGE = Duration.ofMinutes(5)
    static final Duration OLD = Duration.ofHours(1)
    static final Duration YOUNG = Duration.ofMinutes(1)

    // Scenario: sandbox/sandbox-lifecycle / A leftover of this instance is unowned
    // Scenario: sandbox/sandbox-lifecycle / A present claim of the stamped epoch keeps the object owned
    // Scenario: sandbox/sandbox-lifecycle / A replaced or absent claim leaves the object unowned
    // Scenario: sandbox/sandbox-lifecycle / This instance's kept box of a waiting task is not unowned
    // Scenario: sandbox/sandbox-lifecycle / A task under repair is not judged
    def "D15: #why — #verdict"() {
        given: 'this instance holds the tenure t1 under epoch 7; the pass lists #open.size() task(s)'
        def ownership = OwnershipFixture.holding([t1: 7L], open)

        expect:
        ownership.afterListing(MIN_AGE).judge(new StampedObject(task, probe, instance?.value(), epochOf(epoch), age)) == verdict

        where:
        why | task | probe | instance | epoch | age | open || verdict
        'a young object is not judged' | 't9' | false | OTHER | 3 | YOUNG | [] || OwnershipVerdict.YOUNG
        'a young probe is not judged, before row 4' | 't9' | true | THIS | null | YOUNG | [] || OwnershipVerdict.YOUNG
        'a young unstamped object is not judged, before row 3' | 't9' | false | null | null | YOUNG | [] || OwnershipVerdict.YOUNG
        'an object of the live tenure is owned' | 't1' | false | THIS | 7 | OLD | [] || OwnershipVerdict.OWNED_BY_TENURE
        'a probe of the live tenure is owned, before row 4' | 't1' | true | THIS | 7 | OLD | [] || OwnershipVerdict.OWNED_BY_TENURE
        'another instance\'s stamp is never held, though task and epoch match' | 't1' | false | OTHER | 7 | OLD | [] || OwnershipVerdict.UNOWNED
        'an object with no instance label is unstamped' | 't1' | false | null | 7 | OLD | [] || OwnershipVerdict.UNSTAMPED
        'a non-probe with no epoch label is unstamped' | 't1' | false | THIS | null | OLD | [] || OwnershipVerdict.UNSTAMPED
        'an old probe asked for no task is unowned' | 't9' | true | THIS | null | OLD | [] || OwnershipVerdict.PROBE
        'an old probe of an ended tenure is unowned, with no listing' | 't9' | true | THIS | 3 | OLD | [awaitingHuman('t9')] || OwnershipVerdict.PROBE
        'an own leftover whose task awaits a human is row 6, not row 8' | 't9' | false | THIS | 3 | OLD | [awaitingHuman('t9')] || OwnershipVerdict.AWAITING_HUMAN
        'another instance\'s object of a waiting task is row 6' | 't9' | false | OTHER | 3 | OLD | [awaitingHuman('t9')] || OwnershipVerdict.AWAITING_HUMAN
        'an own leftover of a task pending its claim is row 7, not 8' | 't9' | false | THIS | 3 | OLD | [claimPending('t9')] || OwnershipVerdict.UNDER_REPAIR
        'another instance\'s object of a lagging index is row 7, not 9' | 't9' | false | OTHER | 3 | OLD | [lagging('t9', 3)] || OwnershipVerdict.UNDER_REPAIR
        'an own epoch the book no longer holds is a leftover' | 't1' | false | THIS | 6 | OLD | [] || OwnershipVerdict.LEFTOVER
        'an own leftover is row 8 though a claim of its epoch is listed' | 't9' | false | THIS | 3 | OLD | [claimed('t9', 3)] || OwnershipVerdict.LEFTOVER
        'a listed claim of the stamped epoch keeps it owned' | 't9' | false | OTHER | 3 | OLD | [claimed('t9', 3)] || OwnershipVerdict.OWNED_BY_LISTED_CLAIM
        'a claim of another epoch leaves it unowned' | 't9' | false | OTHER | 3 | OLD | [claimed('t9', 4)] || OwnershipVerdict.UNOWNED
        'a task not listed is settled: unowned' | 't9' | false | OTHER | 3 | OLD | [claimed('t8', 3)] || OwnershipVerdict.UNOWNED
    }

    // Scenario: sandbox/sandbox-lifecycle / A seed helper of a live tenure is owned
    def "D15 row 2: an unnamed seed helper older than the minimum age is owned by its task and epoch alone"() {
        given: 'the helper is no probe and carries no name the verdict could read: only its labels'
        def helper = new StampedObject('t1', false, THIS.value(), new ClaimEpoch(7), MIN_AGE.multipliedBy(3))

        expect: 'row 1 does not protect it, row 2 does'
        OwnershipFixture.holding([t1: 7L]).afterListing(MIN_AGE).judge(helper) == OwnershipVerdict.OWNED_BY_TENURE
    }

    def "D15 row 5: a failed listing leaves every object that needs it unjudged, and only those"() {
        given:
        def pass = OwnershipFixture.listingFails([t1: 7L]).afterListing(MIN_AGE)

        expect:
        pass.judge(new StampedObject('t9', false, OTHER.value(), new ClaimEpoch(3), OLD)) == OwnershipVerdict.NO_LISTING
        pass.judge(new StampedObject('t9', false, THIS.value(), new ClaimEpoch(3), OLD)) == OwnershipVerdict.NO_LISTING
        pass.judge(new StampedObject('t1', false, THIS.value(), new ClaimEpoch(7), OLD)) == OwnershipVerdict.OWNED_BY_TENURE
        pass.judge(new StampedObject('t9', true, THIS.value(), null, OLD)) == OwnershipVerdict.PROBE
    }

    def "D15: a listed task is matched by its sanitized key, the key its objects carry"() {
        given: 'the tracker lists the task by its id, the object carries the sanitized key'
        def ownership = OwnershipFixture.holding([:], [claimed('org/repo#7', 3)])

        expect:
        ownership.afterListing(MIN_AGE).judge(new StampedObject('org-repo-7', false, OTHER.value(), new ClaimEpoch(3), OLD)) ==
                OwnershipVerdict.OWNED_BY_LISTED_CLAIM
    }

    def "D15: a listed id that names no box is left out of the match, not a failed pass"() {
        given:
        def ownership = OwnershipFixture.holding([:], [
            claimed('#', 3),
            claimed('t9', 3)
        ])

        expect:
        ownership.afterListing(MIN_AGE).judge(new StampedObject('t9', false, OTHER.value(), new ClaimEpoch(3), OLD)) ==
                OwnershipVerdict.OWNED_BY_LISTED_CLAIM
    }

    def "the verdicts that leave an object unowned are rows 4, 8 and 10, each with its words"() {
        expect:
        OwnershipVerdict.values().findAll {
            it.unowned()
        } == [
            OwnershipVerdict.PROBE,
            OwnershipVerdict.LEFTOVER,
            OwnershipVerdict.UNOWNED
        ]
        OwnershipVerdict.values().every { !it.reason().isBlank() }
        OwnershipVerdict.values()*.reason().toSet().size() == OwnershipVerdict.values().length
    }

    private static ClaimEpoch epochOf(Long token) {
        token == null ? null : new ClaimEpoch(token)
    }

    private static OpenTask lagging(String taskId, long epoch) {
        def claimedTask = claimed(taskId, epoch)
        new OpenTask(new TaskRef(taskId), new TrackerTaskState.Working('someone'), claimedTask.claimVersion(), UntrustedText.tracker(taskId),
                new TrackerFacts(StateLabels.workingOnly(), claimedTask.facts().claim(), BoundaryKind.FINISH))
    }
}
