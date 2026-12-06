package com.github.oinsio.gnomish.app.lease;

import com.github.oinsio.gnomish.app.port.tracker.TaskRef;
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch;
import com.github.oinsio.gnomish.status.DaemonComponent;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * The {@link InstanceHeartbeat}'s held-claim state machine, extracted so that class owns only the
 * beat thread's orchestration (process-invariants.md). Owns the lock guarding the held-claim set
 * and the {@code running}/{@code died}/{@code worker} lifecycle flags: every operation the heartbeat
 * needs is one synchronized method here, so start-vs-empty-stop still race under a single lock (the
 * thread is even created inside {@link #registerAndMaybeStart}, atomically with {@code running}).
 *
 * <p>Each held claim keeps the epoch of the tenure it was registered under (design D16 of
 * harden-verification-integrity): the beat thread writes a lost claim under that epoch, and drops a
 * claim reported gone only while it is still held under the same epoch, so a former tenure's late
 * answer neither marks nor stops beating the tenure that replaced it.
 *
 * <p>Implements FR1 of add-claim-heartbeat; FR13 of harden-verification-integrity. Implements FR2 of fix-reaper-idle-liveness ({@link
 * #liveSnapshot}) and FR7 of add-serve-observability ({@link #state}, {@link #count}).
 */
final class HeldClaims {

    private final Object lock = new Object();
    private final Map<TaskRef, ClaimEpoch> held = new LinkedHashMap<>();
    private boolean running;
    private boolean died;
    private @Nullable Thread worker;

    // Adds ref under epoch (a re-registration replaces the epoch: the newer tenure is the one held)
    // and, if no worker is running, starts one atomically with the running flag (so two concurrent
    // registers can never both start). Returns true iff this call started the worker.
    boolean registerAndMaybeStart(HeldClaim claim, Runnable loopBody, Thread.UncaughtExceptionHandler onDeath) {
        synchronized (lock) {
            held.put(claim.ref(), claim.epoch());
            // Single dynamic return (not two `return true/false` constants): inside this synchronized
            // block a constant boolean return compiles to a store-across-monitorexit-then-reload,
            // which defeats PIT's no-op-return elision and would emit an unkillable equivalent mutant
            // ("replace return with the same constant"). Returning a computed boolean keeps both
            // return-value mutants killable.
            boolean willStart = !running;
            if (willStart) {
                running = true;
                died = false;
                worker = Thread.ofVirtual()
                        .name("gnomish-heartbeat")
                        .uncaughtExceptionHandler(onDeath)
                        .start(DaemonComponent.HEARTBEAT.framing(loopBody));
            }
            return willStart;
        }
    }

    // Test seam: seed a claim without starting the worker, so a spec drives loop() synchronously.
    void seed(HeldClaim claim) {
        synchronized (lock) {
            held.put(claim.ref(), claim.epoch());
        }
    }

    void remove(TaskRef ref) {
        synchronized (lock) {
            held.remove(ref);
        }
    }

    // Drops the claim only while it is still held under the beaten epoch; returns whether it did. A
    // re-claim registered meanwhile replaced the epoch, and its beats must go on (design D16).
    boolean removeIfHeldUnder(HeldClaim claim) {
        synchronized (lock) {
            return held.remove(claim.ref(), claim.epoch());
        }
    }

    // The epoch the claim of ref is held under now, if it is held.
    Optional<ClaimEpoch> epochOf(TaskRef ref) {
        synchronized (lock) {
            return Optional.ofNullable(held.get(ref));
        }
    }

    // Clears running iff no claim remains; returns true when it just stopped (the caller then fires
    // the RUNNING → IDLE state trigger outside the lock).
    boolean stopIfEmpty() {
        synchronized (lock) {
            // Single dynamic return (see registerAndMaybeStart): a constant `return true/false` inside
            // this synchronized block emits an unkillable no-op return mutant under PIT.
            boolean empty = held.isEmpty();
            if (empty) {
                running = false;
            }
            return empty;
        }
    }

    // The abnormal-death transition: clears running so a later register() starts a fresh thread,
    // and records died so state() reports DIED until then.
    void markDied() {
        synchronized (lock) {
            running = false;
            died = true;
        }
    }

    List<HeldClaim> snapshot() {
        synchronized (lock) {
            return held.entrySet().stream()
                    .map(entry -> new HeldClaim(entry.getKey(), entry.getValue()))
                    .toList();
        }
    }

    // The claims actively beaten right now (design D3): held while running, empty once running is
    // cleared even if the set is not — a dead heartbeat's stale claims must not read as live (FR2).
    Set<TaskRef> liveSnapshot() {
        synchronized (lock) {
            return running ? Set.copyOf(held.keySet()) : Set.of();
        }
    }

    HeartbeatWorkerState state() {
        synchronized (lock) {
            if (running) {
                return HeartbeatWorkerState.RUNNING;
            }
            return died ? HeartbeatWorkerState.DIED : HeartbeatWorkerState.IDLE;
        }
    }

    int count() {
        synchronized (lock) {
            return held.size();
        }
    }

    @Nullable
    Thread worker() {
        synchronized (lock) {
            return worker;
        }
    }
}
