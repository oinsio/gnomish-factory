package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdictCategory;
import java.time.Instant;
import java.util.Set;

/**
 * The sweep's rule for the guard of a kept box (design D18 of fix-egress-denial-channel): a guard
 * whose environment key names a main box container the pass listed. It holds the only copy of an
 * interrupted round's denials until a resume records them, so it is the one guard
 * {@link SandboxLifecycleDecision} never disposes on sight: an unowned one is stopped if running and
 * otherwise kept, never disposed by its own age, and is removed only with its box, when the aged
 * reaper disposes the key's triple and reads the guard first. The keys come from the one set the
 * sweep builds from its container listing, the same set that leaves a listed box's volume and
 * network to their container (design D2 of add-serve-sandbox-lifecycle).
 *
 * <p>Implements FR17, NFR-R4 of fix-egress-denial-channel.
 */
final class KeptBoxGuardDecision {

    private final SandboxLifecycleAging aging;
    private final SweepVerdictEmitter verdicts;

    KeptBoxGuardDecision(SandboxLifecycleAging aging, SweepVerdictEmitter verdicts) {
        this.aging = aging;
        this.verdicts = verdicts;
    }

    /**
     * Whether the object is the guard of a kept box.
     *
     * @param mainBoxKeysWithContainer the environment keys of every main box container the pass
     *     listed, built once per pass by the sweep; never null
     */
    static boolean isKeptBoxGuard(SandboxLifecycleClassification c, Set<String> mainBoxKeysWithContainer) {
        return c.role() == ObjectRole.GUARD && mainBoxKeysWithContainer.contains(c.environmentKey());
    }

    /** Stops an unowned guard of a kept box if it runs, and otherwise keeps it with its box. */
    void keepWithItsBox(ListedDockerObject object, SandboxLifecycleClassification c, ObjectTiming timing, Instant now) {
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
}
