package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.app.sandboxlifecycle.OwnershipPass;
import com.github.oinsio.gnomish.app.sandboxlifecycle.OwnershipVerdict;
import com.github.oinsio.gnomish.app.sandboxlifecycle.SkippedVerdictSource;
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdictCategory;
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdictListener;
import com.github.oinsio.gnomish.app.serve.TaskEnvironmentDisposal;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;

/**
 * The per-object decision matrix (`sandbox-lifecycle`, "Sweep decision matrix"): ownership × role ×
 * state. A {@code tracked} object's ownership is the pass's {@link OwnershipPass} verdict — ADR
 * 0021's table, its minimum age included (row 1); {@code manual} asks no ownership and is governed
 * by the minimum age and then age alone (FR7) — including its guard/judge/verification/helper
 * objects, which under {@code tracked} mode are disposed on sight when unowned (design D2) but under
 * {@code manual} mode have no ownership signal other than age, so they follow the SAME
 * running/stopped age policy as a manual main box rather than risk destroying an active manual
 * session's ancillary containers.
 *
 * <p>One guard is the exception to "disposed on sight": the guard of a kept box, whose environment
 * key names a main box container the pass listed (design D18 of fix-egress-denial-channel). It
 * holds the only copy of an interrupted round's denials until a resume records them, so an unowned
 * one is stopped if running and otherwise kept, and is removed only with its box, when the aged
 * reaper disposes the key's triple and reads the guard first. The keys come from the one set the
 * sweep builds from its container listing, the same set that leaves a listed box's volume and
 * network to their container (design D2 of add-serve-sandbox-lifecycle).
 *
 * <p>Implements FR4, FR5, FR7 of add-serve-sandbox-lifecycle; FR12, NFR-R5 of
 * harden-verification-integrity; FR17, NFR-R4 of fix-egress-denial-channel.
 */
final class SandboxLifecycleDecision {

    private final SandboxLifecycleActions actions;
    private final SweepVerdictEmitter verdicts;
    private final SandboxLifecycleAging aging;

    SandboxLifecycleDecision(DockerCli docker, TaskEnvironmentDisposal disposal, SweepVerdictListener listener) {
        this.actions = new SandboxLifecycleActions(docker, disposal);
        this.verdicts = new SweepVerdictEmitter(listener);
        this.aging = new SandboxLifecycleAging(actions, verdicts);
    }

    /**
     * Decides one listed container.
     *
     * @param mainBoxKeysWithContainer the environment keys of every main box container the pass
     *     listed, built once per pass by the sweep; never null
     */
    void decideContainer(
            ListedDockerObject object,
            SandboxLifecycleClassification c,
            ObjectTiming timing,
            OwnershipPass ownership,
            Instant now,
            SandboxLifecycleThresholds thresholds,
            Set<String> mainBoxKeysWithContainer) {
        Duration age = Duration.between(timing.createdAt(), now);
        if (c.mode() != OwnershipMode.TRACKED) {
            if (!young(object, c, age, thresholds)) {
                aging.containerState(object, c, timing, now, thresholds, "manual");
            }
            return;
        }
        OwnershipVerdict verdict = ownership.judge(c.stamped(age));
        boolean keptBoxGuard = c.role() == ObjectRole.GUARD && mainBoxKeysWithContainer.contains(c.environmentKey());
        if (settled(object, c, verdict, age, keptBoxGuard)) {
            return;
        }
        if (verdict == OwnershipVerdict.AWAITING_HUMAN) {
            if (timing.running()) {
                aging.stop(object, c, timing, now, "task awaits a human, running under no live tenure");
            } else {
                verdicts.emit(c, object.name(), SweepVerdictCategory.CHECKED_ALIVE, verdict.reason(), age);
            }
            return;
        }
        if (keptBoxGuard && verdict != OwnershipVerdict.UNSTAMPED) {
            keptWithItsBox(object, c, timing, now);
        } else if (verdict != OwnershipVerdict.UNSTAMPED) {
            aging.containerState(object, c, timing, now, thresholds, "unowned");
        } else if (timing.running()) {
            verdicts.emit(c, object.name(), SweepVerdictCategory.CHECKED_ALIVE, verdict.reason(), age);
        } else {
            aging.containerState(object, c, timing, now, thresholds, "unstamped");
        }
    }

    void decideRemnant(
            ListedDockerObject object,
            SandboxLifecycleClassification c,
            Instant createdAt,
            OwnershipPass ownership,
            Instant now,
            SandboxLifecycleThresholds thresholds) {
        Duration age = Duration.between(createdAt, now);
        String reason;
        if (c.mode() != OwnershipMode.TRACKED) {
            if (young(object, c, age, thresholds)) {
                return;
            }
            reason = "manual remnant";
        } else {
            OwnershipVerdict verdict = ownership.judge(c.stamped(age));
            if (settled(object, c, verdict, age, false)) {
                return;
            }
            if (verdict == OwnershipVerdict.AWAITING_HUMAN) {
                verdicts.emit(c, object.name(), SweepVerdictCategory.CHECKED_ALIVE, verdict.reason(), age);
                return;
            }
            reason = (verdict == OwnershipVerdict.UNSTAMPED ? "unstamped" : "unowned") + " remnant";
        }
        aging.reapByAge(object, c, age, thresholds, reason);
    }

    /**
     * An unowned guard of a kept box (design D18 of fix-egress-denial-channel): stopped if running,
     * otherwise kept, and never disposed by its own age; the aged reaper removes it with its box.
     */
    private void keptWithItsBox(
            ListedDockerObject object, SandboxLifecycleClassification c, ObjectTiming timing, Instant now) {
        if (timing.running()) {
            aging.stop(object, c, timing, now, "unowned running guard of a kept box");
            return;
        }
        verdicts.emit(
                c,
                object.name(),
                SweepVerdictCategory.KEPT_UNDER_THRESHOLD,
                "unowned stopped guard, kept with its box",
                SandboxLifecycleAging.stoppedAge(timing, now));
    }

    /** Whether the object is younger than the minimum age — reported untouched (row 1 for manual). */
    private boolean young(
            ListedDockerObject object,
            SandboxLifecycleClassification c,
            Duration age,
            SandboxLifecycleThresholds thresholds) {
        if (age.compareTo(thresholds.minimumAge()) < 0) {
            verdicts.emit(c, object.name(), SweepVerdictCategory.CHECKED_ALIVE, OwnershipVerdict.YOUNG.reason(), age);
            return true;
        }
        return false;
    }

    /**
     * The verdicts that settle a {@code tracked} object whatever its kind and state, decided
     * identically for a container and a remnant so the two paths can never drift: untouched (young,
     * owned, under repair), unjudged for want of a listing, or — unowned in a role that holds no
     * work — disposed at once.
     *
     * @param keptBoxGuard whether the object is the guard of a listed main box, which holds work
     *     and is therefore never disposed on sight (design D18 of fix-egress-denial-channel)
     * @return whether the object's verdict was emitted, leaving the caller nothing to do
     */
    private boolean settled(
            ListedDockerObject object,
            SandboxLifecycleClassification c,
            OwnershipVerdict verdict,
            Duration age,
            boolean keptBoxGuard) {
        return switch (verdict) {
            case YOUNG, OWNED_BY_TENURE, OWNED_BY_LISTED_CLAIM, UNDER_REPAIR -> {
                verdicts.emit(c, object.name(), SweepVerdictCategory.CHECKED_ALIVE, verdict.reason(), age);
                yield true;
            }
            case NO_LISTING -> {
                verdicts.emitSkipped(c, object.name(), SkippedVerdictSource.TRACKER, verdict.reason(), age);
                yield true;
            }
            case UNSTAMPED, AWAITING_HUMAN -> false;
            case PROBE, LEFTOVER, UNOWNED -> !keptBoxGuard && disposedOnSight(object, c, age);
        };
    }

    /** An unowned object of a role that holds no work is disposed at once (design D2, D14). */
    private boolean disposedOnSight(ListedDockerObject object, SandboxLifecycleClassification c, Duration age) {
        if (!c.role().disposableOnSight()) {
            return false;
        }
        aging.disposeAndEmit(
                object,
                c,
                SweepVerdictCategory.DISPOSED_RECONSTRUCTIBLE,
                "unowned " + SweepVerdictEmitter.roleLabel(c),
                age);
        return true;
    }

    /**
     * The verdict for an object this pass enumerated but could not read: the inspect failed, or
     * its output was not the shape the reader parses (`sandbox-lifecycle` "Unreadable object still
     * gets a verdict"). An object that has since disappeared gets none: either this same pass
     * already reclaimed it through a sibling's key triple, or another instance removed it between
     * the listing and the inspect, so nothing is left undone.
     *
     * @param object the enumerated object whose read failed; never null
     * @param c its classification from the listing labels, which succeeded; never null
     * @param reason what could not be read; never blank
     */
    void skipUnreadable(ListedDockerObject object, SandboxLifecycleClassification c, String reason) {
        if (!actions.stillExists(object)) {
            return;
        }
        verdicts.emitSkipped(c, object.name(), SkippedVerdictSource.RUNTIME, reason, null);
    }
}
