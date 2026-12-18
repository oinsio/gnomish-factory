package com.github.oinsio.gnomish.app.killpoint

import com.github.oinsio.gnomish.app.KeptBoxKill
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer

/**
 * The kill of D20 of model-task-run-aggregate laid over a container row of the matrix (FR17,
 * NFR-R3): the round that parked left its box kept, the row's lifecycle commit lands while the box
 * still stands, and the kill after it leaves the box to the pickup's settlement — which ends at the
 * resume's preparation, after the commit, and runs no round.
 *
 * <p>Each extended row asserts, on top of its own: every step landed with the kept box standing
 * (no step removes a kept box before a lifecycle write); after the pickup, the three facts of NFR-R3
 * ({@link KeptBoxKill#assertSettledOnce}); and the settlement's footprint is part of the row's
 * fingerprint, so a second pass that read the guard again, removed the box again or recorded a
 * denial again fails the idempotence half.
 */
final class KeptBoxRows {

    private KeptBoxRows() {}

    /**
     * @param row a container row over {@link TakeKillPointWorld}s, its premise landed by its world
     * @param closedRoundDenial whether the kept guard also holds the denial the closed round recorded
     * @param pickup {@code (TakeKillPointWorld) -> void}: the row's pickup, or null to keep its own
     * @return the same row, extended
     */
    static KillPointTransition extend(KillPointTransition row, boolean closedRoundDenial, Closure pickup = null) {
        def world = row.world
        def step = row.step
        def fingerprint = row.fingerprint
        def invariant = row.invariant
        row.name = "${row.name}, its kept box settled after the write"
        row.world = {
            def w = world.call() as TakeKillPointWorld
            KeptBoxKill.plant(w.docker, w.taskId, closedRoundDenial)
            w
        }
        row.step = { TakeKillPointWorld w, int index ->
            step.call(w, index)
            assert w.docker.objects.of(TaskIdSanitizer.sanitize(w.taskId)).containsAll(KeptBoxKill.objects(w.taskId)):
            'a step removed the kept box before the pickup'
        }
        if (pickup != null) {
            row.pickup = pickup
        }
        row.fingerprint = { TakeKillPointWorld w ->
            fingerprint.call(w) + [keptBox: KeptBoxKill.footprint(w.docker, w.repoDir, w.taskId)]
        }
        row.invariant = { TakeKillPointWorld w ->
            invariant?.call(w)
            KeptBoxKill.assertSettledOnce(w.docker, w.repoDir, w.taskId)
        }
        row
    }

    /** The settlement a continuation runs after the write: the preparation at the tip's position, and no round. */
    static void settle(TakeKillPointWorld w) {
        KeptBoxKill.settle(w.docker, w.repoDir, w.taskId, w.epochs, w.tipState().position())
    }
}
