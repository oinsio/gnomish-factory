package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.app.sandboxlifecycle.SkippedVerdictSource;
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdictCategory;
import java.time.Duration;
import java.time.Instant;

/**
 * The state half of the decision matrix (`sandbox-lifecycle`, "Sweep decision matrix" and "Aged
 * reaper for kept environments"): what happens to an object once its ownership left it to its
 * state — a running container is stopped (a {@code manual} one only past its running threshold), a
 * stopped one or a remnant is kept until the reap age and disposed after. Escalation is one-way,
 * running → stopped → disposed, and every action is reported as what actually happened: a refused
 * {@code docker} action leaves the object where it was and is reported skipped.
 *
 * <p>Implements FR4, FR5 of add-serve-sandbox-lifecycle; FR12 of harden-verification-integrity.
 */
final class SandboxLifecycleAging {

    private final SandboxLifecycleActions actions;
    private final SweepVerdictEmitter verdicts;

    SandboxLifecycleAging(SandboxLifecycleActions actions, SweepVerdictEmitter verdicts) {
        this.actions = actions;
        this.verdicts = verdicts;
    }

    /**
     * A container its ownership left to its state.
     *
     * @param standing how the object stands, the first word of its reason: {@code manual}, {@code
     *     unowned} or {@code unstamped}; never blank
     */
    void containerState(
            ListedDockerObject object,
            SandboxLifecycleClassification c,
            ObjectTiming timing,
            Instant now,
            SandboxLifecycleThresholds thresholds,
            String standing) {
        if (timing.running()) {
            if (c.mode() == OwnershipMode.MANUAL
                    && runningAge(timing, now).compareTo(thresholds.manualRunningStopAge()) < 0) {
                verdicts.emit(
                        c,
                        object.name(),
                        SweepVerdictCategory.CHECKED_ALIVE,
                        "manual session within running threshold",
                        runningAge(timing, now));
                return;
            }
            stop(
                    object,
                    c,
                    timing,
                    now,
                    c.mode() == OwnershipMode.MANUAL
                            ? "manual running past threshold"
                            : standing + " running " + SweepVerdictEmitter.roleLabel(c));
            return;
        }
        reapByAge(object, c, stoppedAge(timing, now), thresholds, standing + " stopped");
    }

    /**
     * Stops a running container and reports it with the age the decision was made from: how long it
     * has been running (`sandbox-lifecycle`, "Uniform verdict events").
     */
    void stop(
            ListedDockerObject object,
            SandboxLifecycleClassification c,
            ObjectTiming timing,
            Instant now,
            String reason) {
        Duration runningAge = runningAge(timing, now);
        if (actions.stop(object)) {
            verdicts.emit(c, object.name(), SweepVerdictCategory.STOPPED_ORPHAN, reason, runningAge);
        } else {
            verdicts.emitSkipped(c, object.name(), SkippedVerdictSource.RUNTIME, "stop failed: " + reason, runningAge);
        }
    }

    /** Keeps the object under the reap age and disposes it past it. */
    void reapByAge(
            ListedDockerObject object,
            SandboxLifecycleClassification c,
            Duration age,
            SandboxLifecycleThresholds thresholds,
            String reason) {
        if (age.compareTo(thresholds.keptReapAge()) < 0) {
            verdicts.emit(c, object.name(), SweepVerdictCategory.KEPT_UNDER_THRESHOLD, reason, age);
            return;
        }
        disposeAndEmit(object, c, SweepVerdictCategory.DISPOSED_AGED, reason + ", past reap threshold", age);
    }

    /**
     * Acts, then emits what actually happened: a {@code docker} action that failed leaves the object
     * where it was, so it is reported as skipped-no-verdict (the "runtime error during evaluation"
     * row of `sandbox-lifecycle`) rather than as a disposal that never took place. A removal that
     * took place carries the count of the denials read from the guard it removed (design D17 of
     * fix-egress-denial-channel).
     */
    void disposeAndEmit(
            ListedDockerObject object,
            SandboxLifecycleClassification c,
            SweepVerdictCategory category,
            String reason,
            Duration age) {
        SandboxLifecycleActions.Removal removal = actions.dispose(c, object);
        if (removal.gone()) {
            verdicts.emitRemoval(c, object.name(), category, reason, age, removal.guardDenials());
        } else {
            verdicts.emitSkipped(c, object.name(), SkippedVerdictSource.RUNTIME, "dispose failed: " + reason, age);
        }
    }

    /**
     * How long a stopped container has been stopped: from its finish, or its creation when the
     * runtime reports no finish — the quantity the reap age is measured against.
     */
    static Duration stoppedAge(ObjectTiming timing, Instant now) {
        Instant finishedAt = timing.finishedAt() != null ? timing.finishedAt() : timing.createdAt();
        return Duration.between(finishedAt, now);
    }

    /**
     * How long a running container has been running: from its start, or its creation when the
     * runtime reports no start — the quantity the manual threshold is measured against.
     */
    private static Duration runningAge(ObjectTiming timing, Instant now) {
        Instant startedAt = timing.startedAt() != null ? timing.startedAt() : timing.createdAt();
        return Duration.between(startedAt, now);
    }
}
