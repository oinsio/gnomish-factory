package com.github.oinsio.gnomish.app.lease;

import com.github.oinsio.gnomish.app.port.tracker.TaskRef;
import com.github.oinsio.gnomish.app.port.tracker.Tracker;
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch;
import com.github.oinsio.gnomish.domain.engine.port.Sleeper;
import com.github.oinsio.gnomish.domain.engine.time.TimeEquipment;
import com.github.oinsio.gnomish.logtext.RepeatSuppressor;
import com.github.oinsio.gnomish.logtext.ShutdownPhase;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The instance-level heartbeat thread (design D3): ONE virtual thread per process that, on the
 * configured interval, beats EVERY {@code Working} claim the instance holds, writing a progress line
 * via {@link HeartbeatProgress}. Beating is the instance's duty, independent of the gnome — claim
 * liveness answers "is the holder process alive", never "is the work progressing" (FR1). The {@code
 * tracker.heartbeat} call and its beat-failure taxonomy (design D7, FR8) live in {@link
 * HeartbeatBeater}; the held-claim state machine and its lock live in {@link HeldClaims}.
 *
 * <p><b>Lifecycle.</b> The thread auto-starts on the FIRST {@link #register(TaskRef, ClaimEpoch)} and stops
 * itself after any tick whose held set is empty; start and the empty-and-stop decision share one
 * lock (in {@link HeldClaims}), so a claim registered exactly as the thread stops is never lost. An
 * <i>abnormal</i> death (an {@code Error} or a throwing sleeper) is not resurrected — the designed
 * degradation (design D3): beats stop, the claim goes stale, a reaper returns it. {@link
 * #onWorkerDeath} only makes it loud — ERROR normally, WARN without a stack once {@link
 * ShutdownPhase} says the stop caused it (FR9 of harden-logging-observability) — clears {@code
 * running} so a later {@link #register}
 * starts a fresh thread, and fires the {@link HeartbeatStateListener} so {@code died} reaches the
 * snapshot immediately (FR7). Each tick beats a lock-taken snapshot of this instance's own claims
 * (never held across a network write); a claim {@link HeartbeatBeater} reports gone is surfaced
 * through the {@link ClaimLostSink} and dropped without stopping the thread.
 *
 * <p><b>Self-fencing (FR13 of harden-task-branch-contract).</b> Each held claim carries the instant
 * of its last <i>confirmed</i> beat. When that instant falls further behind than the lost-detection
 * threshold, the claim is surfaced as unconfirmed through the same {@link ClaimLostSink}, and the
 * run freezes its writes at the next boundary until it re-verifies. The threshold is strictly
 * earlier than the reaper's reassignment threshold, so a holder stops writing before any other
 * instance can be handed the task. A beat that lands confirms the claim again and lifts the freeze;
 * the thread keeps beating throughout, since an outage that ends is not a lost claim.
 *
 * <p><b>Tenure of a beat (design D16 of harden-verification-integrity).</b> A claim is registered
 * with the epoch of its tenure, and each tick beats a snapshot of the claims with their epochs: a
 * lost claim is reported under the epoch the beat was made for, and dropped only while it is still
 * held under that epoch. A former tenure's answer that arrives after the same task was claimed
 * again is thus recorded under the former epoch and leaves the new tenure's beats running.
 *
 * <p>Implements FR1, FR8 of add-claim-heartbeat. Implements FR7 of add-serve-observability (the
 * {@link HeartbeatVitals} read-model and the {@link HeartbeatStateListener} state trigger).
 * Implements FR13 of harden-task-branch-contract; FR13 of harden-verification-integrity.
 */
public final class InstanceHeartbeat implements ClaimBeat, HeartbeatVitals {

    private static final Logger log = LoggerFactory.getLogger(InstanceHeartbeat.class);

    private final HeartbeatBeater beater;
    private final Sleeper sleeper;
    private final Duration interval;
    private final ClaimLostSink claimLostSink;
    private final InstantSource clock;
    private final HeartbeatStateListener stateListener;
    private final HeldClaims claims = new HeldClaims();
    private final Duration lostDetection;
    private final Map<TaskRef, Instant> lastConfirmedAt = new ConcurrentHashMap<>();

    /** The tick streak's edge logging; the per-claim streaks belong to {@link HeartbeatBeater}. */
    private final HeartbeatTickLog tickLog;

    private volatile Instant lastTickAt;

    /**
     * Equivalent to the {@link HeartbeatStateListener}-taking constructor with {@link
     * HeartbeatStateListener#IGNORE} — every caller with no snapshot writer to wake, e.g. {@code take}.
     */
    public InstanceHeartbeat(
            Tracker tracker,
            HeartbeatProgress progress,
            TimeEquipment time,
            Duration interval,
            ClaimLostSink claimLostSink) {
        this(tracker, progress, time, interval, claimLostSink, HeartbeatStateListener.IGNORE);
    }

    /**
     * Equivalent to the {@link BeatTiming}-taking constructor with the lost-detection threshold
     * defaulted to {@code interval} — the shape every caller that predates self-fencing keeps.
     * Production wiring supplies the timing whole, derived by {@link LeaseThresholds#beatTiming}
     * from the same config the reaper's TTL is (see {@code TakeHeartbeat}), so the two stay in their
     * required order.
     */
    public InstanceHeartbeat(
            Tracker tracker,
            HeartbeatProgress progress,
            TimeEquipment time,
            Duration interval,
            ClaimLostSink claimLostSink,
            HeartbeatStateListener stateListener) {
        this(tracker, progress, time, new BeatTiming(interval, interval), claimLostSink, stateListener);
    }

    /**
     * Wires the collaborators the beat thread reads each tick.
     *
     * @param tracker the port the beat writes through; never null
     * @param progress the engine-event-fed progress source for the payload
     * @param time the time equipment (virtual under test): its sleeper waits the beat interval, its
     *     clock is the source of the {@code alive-at} instant (design D20 of
     *     supervise-daemon-loops-and-embed-dashboard)
     * @param timing the beat interval (design D8 default 5 min) and how far a claim's last
     *     confirmed beat may fall behind before the holder stops writing at its next boundary
     *     (FR13); in production the threshold is strictly shorter than the reaper's reassignment
     *     threshold, which is what leaves the holder a grace window to recover in
     * @param claimLostSink the seam a lost claim is surfaced through
     * @param stateListener woken after every {@link #state()} transition (FR7, design D4); {@link
     *     HeartbeatStateListener#IGNORE} absent a writer to wake
     */
    public InstanceHeartbeat(
            Tracker tracker,
            HeartbeatProgress progress,
            TimeEquipment time,
            BeatTiming timing,
            ClaimLostSink claimLostSink,
            HeartbeatStateListener stateListener) {
        this.lostDetection = timing.lostDetection();
        // The edge-logging owner for the two streaks this thread can run: each claim's beat
        // failures (namespaced by HeartbeatBeater) and the tick itself failing. Built here, on the
        // heartbeat's own time source (FR19 of supervise-daemon-loops-and-embed-dashboard), rather
        // than injected because it is log-plane only — it decides how a repeated failure is
        // *said*, never what the beat does. FR4 of harden-logging-observability. The beater holds
        // no clock: it is handed each tick's instant, so this local is the one source of both the
        // alive-at stamps and the suppressor's periods (task 3.9).
        InstantSource clock = time.clock();
        RepeatSuppressor suppressor = new RepeatSuppressor(clock, timing.rollUp());
        this.tickLog = new HeartbeatTickLog(suppressor);
        this.beater = new HeartbeatBeater(tracker, progress, suppressor);
        this.sleeper = time.sleeper();
        this.interval = timing.interval();
        this.claimLostSink = claimLostSink;
        this.clock = clock;
        this.stateListener = stateListener;
        this.lastTickAt = clock.instant();
    }

    /**
     * Registers a newly claimed task under its tenure's epoch and starts the beat thread on the first
     * claim; a second registration of a held ref replaces the epoch. Implements FR1 of
     * add-claim-heartbeat (design D3); FR13 of harden-verification-integrity (design D16).
     *
     * @param ref the claimed task to begin beating; never null
     * @param epoch the epoch of the tenure the claim was issued with; never null
     */
    @Override
    public void register(TaskRef ref, ClaimEpoch epoch) {
        // A tenure starts confirmed: the claim was just acquired, so its liveness is known now and
        // the lost-detection clock runs from here rather than from some earlier tenure's beat.
        lastConfirmedAt.put(ref, clock.instant());
        // IDLE/DIED → RUNNING is the FR7 trigger; a register onto a running worker fires nothing.
        if (claims.registerAndMaybeStart(new HeldClaim(ref, epoch), this::loop, this::onWorkerDeath)) {
            notifyStateChanged();
        }
    }

    // The worker's UncaughtExceptionHandler; runs only on the abnormal exit (a normal loop() return
    // clears running without throwing). Not resurrected (design D3), only made loud and restart-safe.
    private void onWorkerDeath(Thread dead, Throwable e) {
        if (ShutdownPhase.inProgress()) {
            // FR9 of harden-logging-observability: the stop interrupted this worker on purpose, so
            // the held claims going stale is the designed outcome, not lost work.
            // throwable-not-subject: an interrupt's stack describes the stop, not a defect.
            log.warn(
                    OperatorEvent.HEARTBEAT_THREAD_STOPPED_BY_SHUTDOWN.head()
                            + "heartbeat thread {} stopped by the daemon shutdown ({}); held claims fall back to the lease TTL",
                    dead.getName(),
                    e.getClass().getSimpleName());
        } else {
            log.error(
                    OperatorEvent.HEARTBEAT_THREAD_DIED.head()
                            + "heartbeat thread {} died; held claims will go stale and be reaped",
                    dead.getName(),
                    e);
        }
        claims.markDied();
        // RUNNING → DIED, the FR7 trigger: wakes the writer so `died` lands immediately (design D4).
        notifyStateChanged();
    }

    /**
     * Stops beating {@code ref}; the thread stops itself after the next tick that finds no claim
     * held. Called on release, terminal result, or claim loss. Implements FR1 of add-claim-heartbeat.
     *
     * @param ref the task to stop beating; never null
     */
    @Override
    public void unregister(TaskRef ref) {
        claims.remove(ref);
        forgetBeats(ref);
    }

    @Override
    public Optional<ClaimEpoch> epochOf(TaskRef ref) {
        return claims.epochOf(ref);
    }

    private void forgetBeats(TaskRef ref) {
        lastConfirmedAt.remove(ref);
        // A claim released mid-outage has no streak left to roll up, and leaving one behind would
        // grow the suppressor's map for the life of the process (FR4).
        beater.forget(ref);
    }

    // Package-private so a spec drives the loop synchronously (seeded via seedHeldForTest, with a
    // sleeper that eventually throws a bound) rather than a background test that would hang.
    void loop() {
        while (true) {
            sleeper.sleep(interval);
            if (claims.stopIfEmpty()) {
                // RUNNING → IDLE: the normal empty-set stop is an FR7 transition too. Outside the lock.
                notifyStateChanged();
                return;
            }
            tickGuarded();
        }
    }

    /**
     * One tick under the loop's own guard: a collaborator bug must cost one tick, not the beat
     * thread (design D3). Package-private and separate from {@link #loop} so a spec drives both
     * edges — the failure and the recovery that closes it — synchronously, instead of racing the
     * worker thread for them.
     */
    void tickGuarded() {
        try {
            tick();
            tickLog.recovered();
        } catch (RuntimeException e) {
            tickLog.failed(e);
        }
    }

    // Fires the FR7 state trigger (design D4). A listener that throws must never break beating or
    // the lifecycle (NFR-R1), so its failure is caught and logged. Always called outside the lock.
    private void notifyStateChanged() {
        try {
            stateListener.onStateChanged();
        } catch (RuntimeException e) {
            log.warn(
                    OperatorEvent.HEARTBEAT_STATE_LISTENER_FAILED.head()
                            + "heartbeat state listener failed; snapshot write may wait for the next timer beat",
                    e);
        }
    }

    void seedHeldForTest(TaskRef ref, ClaimEpoch epoch) { // test seam: seed without starting the worker
        claims.seed(new HeldClaim(ref, epoch));
    }

    // Package-private: the deterministic beat specs drive one tick directly.
    void tick() {
        Instant now = clock.instant();
        lastTickAt = now;
        for (HeldClaim claim : claims.snapshot()) {
            TaskRef ref = claim.ref();
            switch (beater.beat(ref, now)) {
                case CLAIM_GONE -> {
                    // D16: written under the tenure this beat was made for, and dropped only while
                    // still held under it — a re-claim registered meanwhile keeps being beaten.
                    claimLostSink.claimLost(ref, claim.epoch());
                    if (claims.removeIfHeldUnder(claim)) {
                        forgetBeats(ref);
                    }
                }
                case BEATEN -> {
                    lastConfirmedAt.put(ref, now);
                    claimLostSink.claimConfirmed(ref);
                }
                case UNCONFIRMED -> fenceIfOverdue(ref, now);
            }
        }
    }

    /**
     * Surfaces {@code ref} as unconfirmed once its last confirmed beat is older than the
     * lost-detection threshold (FR13). Called on every unconfirmed beat rather than once, so the
     * signal survives a sink that was wired later, and because repeating it is idempotent.
     */
    private void fenceIfOverdue(TaskRef ref, Instant now) {
        Instant confirmed = lastConfirmedAt.get(ref);
        if (confirmed == null || Duration.between(confirmed, now).compareTo(lostDetection) < 0) {
            return;
        }
        log.warn(
                OperatorEvent.CLAIM_UNCONFIRMED_WRITES_FROZEN.head()
                        + "claim for {} unconfirmed for longer than {}; freezing writes until it is re-verified",
                ref.id(),
                lostDetection);
        claimLostSink.claimUnconfirmed(ref);
    }

    @Nullable
    Thread worker() { // package-private: lifecycle specs join the worker to observe a stop
        return claims.worker();
    }

    /**
     * A snapshot of the claims this instance is actively beating right now (design D3), read by a
     * {@code StandingReaper} to exclude them from staleness checks; empty once the worker is not
     * running — a dead heartbeat's stale claims must NOT read as live. Implements FR2 of
     * fix-reaper-idle-liveness.
     *
     * @return the currently live claims; never null, empty when not running
     */
    public Set<TaskRef> liveClaimsSnapshot() {
        return claims.liveSnapshot();
    }

    @Override
    public HeartbeatWorkerState state() {
        return claims.state();
    }

    @Override
    public Instant lastTickAt() {
        return lastTickAt;
    }

    @Override
    public int heldClaims() {
        return claims.count();
    }
}
