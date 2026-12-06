package com.github.oinsio.gnomish.app.serve;

import com.github.oinsio.gnomish.app.ClaimTenure;
import com.github.oinsio.gnomish.app.lease.ClaimLossFlag;
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource;
import com.github.oinsio.gnomish.app.port.tracker.TaskRef;
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@code serve} SIGTERM shutdown sequence (FR11, design D9, M3): stop claiming immediately,
 * let every in-flight slot stop at its next round boundary within the grace window, release the
 * claims of whichever slots made it, then kill the process tree so no gnome subprocess outlives
 * the daemon regardless of the outcome.
 *
 * <p><b>Reuses the claim-loss round-boundary mechanism verbatim.</b> Step two does not invent a
 * new stop signal: it flags every {@link SlotLedger#occupiedRefs()} entry lost in the SAME {@link
 * ClaimLossFlag} instance the heartbeat already shares with every slot (via {@code
 * TakeHeartbeat}/{@code TakeSlotRunner}), with the shutdown-specific {@link #SHUTDOWN_REASON}. The
 * existing round-boundary check ({@code RevocationCheckingAttemptPersistence}, consulted after
 * every committed engine round) already reacts to a set flag exactly as FR11 requires: salvage any
 * uncommitted leftovers, best-effort push the branch, post a "work stopped" note carrying the
 * reason, and release the claim. The release itself returns nothing to {@code Ready}: the
 * working label stays and the reaper restores the queue once the claim is stale (FR15 of
 * add-tracker-port — the deliberate, fenced immediate return is {@code add-claim-return}'s verb),
 * so the grace window buys a clean round boundary, not a shorter wait. A round that outlives the
 * grace window is deliberately left alone (design risk note: "most SIGTERM stops send mid-round
 * tasks down the TTL path by design") — this sequence still proceeds to kill the process tree and
 * let the process exit; the existing lease/reaper path (add-claim-heartbeat) recovers that task
 * later via its TTL.
 *
 * <p>Idempotent and safe to call more than once or after an already-stopped run: re-flagging an
 * already-lost ref is a no-op ({@link ClaimLossFlag#claimLost(TaskRef,
 * com.github.oinsio.gnomish.domain.branch.ClaimEpoch, String)} only records the first reason), {@link SlotLedger#awaitDrained(Duration)} on an already-empty ledger returns
 * {@code true} immediately, and killing an already-empty process tree is a no-op. This is what
 * lets ONE JVM shutdown hook safely cover both the SIGTERM path (a running feed thread, slots
 * possibly occupied) and the ordinary post-drain normal-exit path (no feed thread, slots already
 * empty — see {@code ServeCommand}'s wiring).
 *
 * <p>Also stops the {@link DaemonLoops} — the standing reaper (fix-reaper-idle-liveness FR4), the
 * worktree janitor and the sandbox sweep tick — right after the claim-loss flagging and before the
 * grace wait (design D9 of supervise-daemon-loops-and-embed-dashboard), so no disposal or sweep
 * starts against a slot that is still releasing its environment. That stop is non-blocking and
 * idempotent (design D4), so a second pass is a no-op for the loops too.
 *
 * <p>Implements FR11, D9, M3 of add-factory-serve; FR4 of fix-reaper-idle-liveness; D9 of
 * supervise-daemon-loops-and-embed-dashboard; FR13 of harden-verification-integrity.
 */
public record ServeShutdown(
        SlotLedger slotLedger,
        ClaimTenure tenure,
        ClaimEpochSource epochs,
        Duration grace,
        ProcessTreeKiller processTreeKiller,
        DaemonLoops daemonLoops) {

    private static final Logger log = LoggerFactory.getLogger(ServeShutdown.class);

    /**
     * Design D9: the shutdown-specific reason folded into the round-boundary "work stopped" note.
     * Says "signal", not "SIGTERM": the JVM runs this sequence for SIGINT too, and the note is read
     * by a human on the tracker who would otherwise be told the wrong thing about half the stops
     * (task 3.4 of harden-logging-observability).
     */
    public static final String SHUTDOWN_REASON = "daemon shutting down (signal)";

    /**
     * @param slotLedger the shared slot ledger whose {@link SlotLedger#occupiedRefs()} names the
     *     in-flight claims to flag, and whose {@link SlotLedger#awaitDrained(Duration)} is the
     *     grace-window wait; never null
     * @param tenure the heartbeat's tenure every slot shares: the beat whose captured epochs the
     *     flags are written under, and the SAME flag instance every slot's round-boundary check
     *     consults (design D16 of harden-verification-integrity); never null
     * @param epochs the process's tenure book, read for a slot whose claim is issued and assigned
     *     but not yet registered for beating: the book holds that tenure's epoch from the claim on
     *     (D16 of harden-verification-integrity); never null
     * @param grace the configured SIGTERM grace window ({@code factory.serve.sigterm-grace});
     *     positive
     * @param processTreeKiller the final "kill any gnome subprocess" step; never null
     * @param daemonLoops the daemon-lifetime supervised loops (reaper, janitor, sweep tick) stopped
     *     before the grace wait (D9 of supervise-daemon-loops-and-embed-dashboard); never null
     */
    public ServeShutdown {}

    /**
     * Runs the full sequence once: interrupt {@code feedThread} (stop claiming immediately, FR11),
     * flag every occupied slot's claim as gracefully stopping, stop the daemon loops (design D9 of
     * supervise-daemon-loops-and-embed-dashboard), wait up to the configured grace window for the slots to
     * release, then unconditionally kill the process tree.
     *
     * @param feedThread the running feed thread to interrupt first; {@code null} when the caller
     *     has nothing to interrupt (the drain path, whose feed loop already stopped itself before
     *     this runs — see {@code ServeCommand}'s wiring)
     */
    public void shutdown(@Nullable Thread feedThread) {
        if (feedThread != null) {
            feedThread.interrupt();
        }

        Set<TaskRef> occupied = slotLedger.occupiedRefs();
        for (TaskRef ref : occupied) {
            epochOf(ref).ifPresent(epoch -> tenure.lossFlag().claimLost(ref, epoch, SHUTDOWN_REASON));
        }
        daemonLoops.stop();

        boolean allReleased = awaitDrainedQuietly();
        if (!occupied.isEmpty()) {
            log.info(
                    "serve shutdown: {} in-flight task(s) at SIGTERM, all released within grace={}: {}",
                    occupied.size(),
                    grace,
                    allReleased);
        }

        processTreeKiller.killDescendants();
    }

    /**
     * The epoch the stop of {@code ref}'s slot is written under: the one the beat captured at
     * registration, or — for a slot claimed and assigned whose run has not registered its beat yet
     * ({@code TakeClaimAndWork.dispatchAfterClaim} registers after {@code fetchTask}) — the epoch the
     * book recorded at the claim, the same tenure the run's round-boundary check reads. A slot with
     * neither holds no tenure to stop (D16 of harden-verification-integrity).
     */
    private Optional<ClaimEpoch> epochOf(TaskRef ref) {
        Optional<ClaimEpoch> captured = tenure.beat().epochOf(ref);
        return captured.isPresent() ? captured : epochs.epochFor(ref.id());
    }

    private boolean awaitDrainedQuietly() {
        try {
            return slotLedger.awaitDrained(grace);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
