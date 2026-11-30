package com.github.oinsio.gnomish.app.sandboxlifecycle;

import com.github.oinsio.gnomish.app.git.TaskIdSanitizer;
import com.github.oinsio.gnomish.app.lease.LiveTenures;
import com.github.oinsio.gnomish.app.lease.TrackerRecoveryOwner;
import com.github.oinsio.gnomish.app.lease.TrackerShape;
import com.github.oinsio.gnomish.app.lease.TrackerShapeClassifier;
import com.github.oinsio.gnomish.app.port.git.InvalidTaskIdException;
import com.github.oinsio.gnomish.app.port.tracker.ClaimFacts;
import com.github.oinsio.gnomish.app.port.tracker.InstanceId;
import com.github.oinsio.gnomish.app.port.tracker.OpenTask;
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One pass of {@link BoxOwnership}: ADR 0021's verdict table ("What the sweep may judge"), read top
 * down, the first matching row deciding, over the live tenures and the instance read when the pass
 * began. The open-task listing is made the first time an object reaches row 5 — a {@code tracked}
 * object that is no probe and carries no epoch of a live tenure of this instance — and only then,
 * so a pass whose every object is held, young, unstamped or a probe makes none (NFR-C2).
 *
 * <p>Confined to the thread running the pass: the memo of the listing is a plain field.
 *
 * <p>Implements FR12, NFR-R3, NFR-C2 of harden-verification-integrity.
 */
final class TenureOwnershipPass implements OwnershipPass {

    private static final Logger log = LoggerFactory.getLogger(TenureOwnershipPass.class);

    private final LiveTenures tenures;
    private final InstanceId instance;
    private final OwnershipListing listing;
    private final Duration minimumAge;
    private boolean listingRead;
    private @Nullable Map<String, OpenTask> listedTasks;

    TenureOwnershipPass(LiveTenures tenures, InstanceId instance, OwnershipListing listing, Duration minimumAge) {
        this.tenures = tenures;
        this.instance = instance;
        this.listing = listing;
        this.minimumAge = minimumAge;
    }

    @Override
    public OwnershipVerdict judge(StampedObject object) {
        ClaimEpoch epoch = object.epoch();
        boolean ownStamp = instance.value().equals(object.instance());
        if (object.age().compareTo(minimumAge) < 0) {
            return OwnershipVerdict.YOUNG;
        }
        if (ownStamp && epoch != null && tenures.holds(object.taskKey(), epoch)) {
            return OwnershipVerdict.OWNED_BY_TENURE;
        }
        if (object.instance() == null || (epoch == null && !object.probe())) {
            return OwnershipVerdict.UNSTAMPED;
        }
        if (object.probe()) {
            return OwnershipVerdict.PROBE;
        }
        Map<String, OpenTask> open = listed();
        if (open == null) {
            return OwnershipVerdict.NO_LISTING;
        }
        @Nullable OpenTask task = open.get(object.taskKey());
        TrackerRecoveryOwner recovery =
                task == null ? TrackerRecoveryOwner.NONE : shapeOf(task).recoveryOwner();
        if (recovery == TrackerRecoveryOwner.HUMAN) {
            return OwnershipVerdict.AWAITING_HUMAN;
        }
        if (recovery == TrackerRecoveryOwner.REAPER) {
            return OwnershipVerdict.UNDER_REPAIR;
        }
        if (ownStamp) {
            return OwnershipVerdict.LEFTOVER;
        }
        return task != null && claimOf(task, epoch) ? OwnershipVerdict.OWNED_BY_LISTED_CLAIM : OwnershipVerdict.UNOWNED;
    }

    private static TrackerShape shapeOf(OpenTask task) {
        return TrackerShapeClassifier.classify(task.facts());
    }

    /** Whether the task's listed claim is the tenure the object was stamped under (rows 9, 10). */
    private static boolean claimOf(OpenTask task, @Nullable ClaimEpoch epoch) {
        return task.facts().claim() instanceof ClaimFacts.Live live
                && live.version().epoch().equals(epoch);
    }

    /** The pass's one listing, by base task key; null when the tracker could not be read (row 5). */
    private @Nullable Map<String, OpenTask> listed() {
        if (!listingRead) {
            listingRead = true;
            listedTasks = list();
        }
        return listedTasks;
    }

    private @Nullable Map<String, OpenTask> list() {
        List<OpenTask> openTasks;
        try {
            openTasks = listing.listOpen();
        } catch (RuntimeException e) {
            // Each object this leaves unjudged gets its own skipped verdict naming the tracker, so
            // the failure is said where it matters; the cause is diagnosis detail.
            log.debug("sweep ownership listing failed; objects that need it are not judged this pass", e);
            return null;
        }
        Map<String, OpenTask> byKey = new HashMap<>();
        for (OpenTask task : openTasks) {
            try {
                byKey.putIfAbsent(TaskIdSanitizer.sanitize(task.ref().id()), task);
            } catch (InvalidTaskIdException namesNoBox) {
                // No box can carry this task's key, so no listed object can be matched to it.
            }
        }
        return byKey;
    }
}
