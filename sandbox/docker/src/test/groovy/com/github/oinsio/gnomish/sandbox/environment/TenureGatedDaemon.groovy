package com.github.oinsio.gnomish.sandbox.environment

import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The real-thread order of {@code TenureOrderSpec} (design D15 of harden-verification-integrity;
 * {@code testing.md}, "A scheduling order is never a premise"): the scripted daemon holds the creating
 * slot before the commands a {@link Gate} names, until the spec's pass has run, and records each
 * {@code run --rm} helper while its command runs, so a listing sees it with the labels its command
 * carries, as a daemon lists a running container.
 */
final class TenureGatedDaemon {

    private final ScriptedSandboxDocker docker
    private final long boundSeconds

    /** The gates, each with the command it holds the slot before. */
    private final Map<Closure<Boolean>, Gate> gates = new ConcurrentHashMap<>()

    /** The {@code run --rm} helpers whose command is running now, by a name of the spec's own. */
    private final Map<String, Map<String, String>> inFlight = new ConcurrentHashMap<>()

    TenureGatedDaemon(ScriptedSandboxDocker docker, long boundSeconds) {
        this.docker = docker
        this.boundSeconds = boundSeconds
        Closure<DockerResult> scripted = docker.onRun
        docker.onRun = { List<String> args ->
            String helper = args.take(2) == ['run', '--rm'] ? 'helper-' + docker.runs.size() : null
            if (helper != null) {
                inFlight[helper] = ScriptedDockerObjects.labels(args)
            }
            try {
                gates.findAll { it.key.call(args) }.values().each { it.hold() }
                // The guard answers running only once its creation was recorded, so the box creates
                // its own guard, as against a real daemon (the answer BoxNameMintingSpec gives).
                boolean guardProbe = args.take(3) == [
                    'inspect',
                    '-f',
                    '{{.State.Running}}'
                ]
                boolean created = docker.runs.any {
                    it.take(3) == ['run', '-d', '--name'] && it[3] == args.last()
                }
                guardProbe && !created ? DockerResult.of(1, '', 'No such object') : scripted(args)
            } finally {
                if (helper != null) {
                    inFlight.remove(helper)
                }
            }
        }
    }

    /** A hold of the slot before the first command {@code command} matches. */
    Gate gate(Closure<Boolean> command) {
        def gate = new Gate(boundSeconds)
        gates[command] = gate
        gate
    }

    /** The helpers in flight now, as a listing would see them. */
    Map<String, Map<String, String>> inFlightNow() {
        new LinkedHashMap<>(inFlight)
    }

    /** The creating slot: {@code body} on a platform thread of its own. */
    static Slot slot(long boundSeconds, Closure<?> body) {
        new Slot(boundSeconds, body)
    }

    /** One hold of the creating slot: it arrives, and waits for the pass to release it. */
    static final class Gate {
        private final CountDownLatch arrived = new CountDownLatch(1)
        private final CountDownLatch released = new CountDownLatch(1)
        private final long boundSeconds

        private Gate(long boundSeconds) {
            this.boundSeconds = boundSeconds
        }

        void hold() {
            if (arrived.count == 0) {
                return // held once: the first command of its kind for the box
            }
            arrived.countDown()
            assert released.await(boundSeconds, TimeUnit.SECONDS): 'the pass never released the slot'
        }

        /** Waits until the slot is held here, runs {@code pass}, then lets the slot go on. */
        def <T> T whileHeld(Closure<T> pass) {
            assert arrived.await(boundSeconds, TimeUnit.SECONDS): 'the slot never reached the gate'
            T result = pass()
            released.countDown()
            result
        }
    }

    /** The creating slot's thread, its failure rethrown at the join. */
    static final class Slot {
        private final Thread thread
        private final long boundSeconds
        private volatile Throwable failure

        private Slot(long boundSeconds, Closure<?> body) {
            this.boundSeconds = boundSeconds
            thread = Thread.ofPlatform().start {
                try {
                    body.call()
                } catch (Throwable t) {
                    failure = t
                }
            }
        }

        void join() {
            assert thread.join(Duration.ofSeconds(boundSeconds)): 'the slot did not finish'
            if (failure != null) {
                throw failure
            }
        }
    }
}
