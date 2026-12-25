package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.app.sandboxlifecycle.OwnershipFixture
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdict
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdictListener
import java.time.Duration
import java.time.Instant
import spock.lang.Specification

/**
 * The shared fixture of the `sandbox-lifecycle` decision-matrix specs: one clock instant, one set
 * of thresholds, and the hand-built classification/timing/object constructors every matrix row
 * needs. The matrix itself is split by the axis each spec drives — tracked ownership, manual
 * ownership, container-less remnants — so no single file carries the whole table (file-size
 * target, `process-invariants.md`).
 *
 * <p>FR4, FR5, FR7, FR9, NFR-S2, M4 of add-serve-sandbox-lifecycle.
 */
abstract class SandboxLifecycleDecisionSpecBase extends Specification {

    static final Instant NOW = Instant.parse('2026-08-07T12:00:00Z')
    static final Duration MIN_AGE = Duration.ofMinutes(5)
    static final Duration REAP = Duration.ofDays(7)
    static final Duration MANUAL_THRESHOLD = Duration.ofHours(24)
    static final def THRESHOLDS = new SandboxLifecycleThresholds(MIN_AGE, REAP, MANUAL_THRESHOLD)
    static final def OLD = NOW - Duration.ofDays(30)
    /** A pass of this instance holding the tenure of the task {@code alive} under the stamp's epoch. */
    static final def LIVE = OwnershipFixture.holding([alive: StampFixture.EPOCH.token()]).afterListing(MIN_AGE)
    /** A pass of this instance holding no tenure: every stamped object is a leftover (row 8). */
    static final def UNOWNED = OwnershipFixture.holding().afterListing(MIN_AGE)
    /** A pass whose tracker listing fails (row 5). */
    static final def NO_VERDICT = OwnershipFixture.listingFails().afterListing(MIN_AGE)
    /** A pass that listed no main box container: no guard is the guard of a kept box (design D18). */
    static final Set<String> NO_BOXES = Set.of()

    def docker = new RecordingDockerCli()
    /** Every box of a key the pass disposes is gone unless a feature answers otherwise (D22). */
    def disposal = Mock(KeyDisposal, defaultResponse: GoneDisposalResponse.INSTANCE)
    def verdicts = []
    SweepVerdictListener listener = { SweepVerdict v -> verdicts << v }
    def decision = new SandboxLifecycleDecision(docker, disposal, listener)

    def setup() {
        // The existence probe of an object the pass could not read answers "gone" for the features
        // that are not about one.
        docker.onRun = { List<String> args ->
            existenceProbe(args) ? absent() : DockerResult.of(0, '', '')
        }
    }

    /**
     * The "is this object still there" read: the listing by the object's own name
     * ({@link DockerLifecycleCommands#listByName}).
     */
    protected static boolean existenceProbe(List<String> args) {
        args.any { it.startsWith('name=') }
    }

    /** The probe's answer that the object is gone: an answered listing that does not name it. */
    protected static DockerResult absent() {
        DockerResult.of(0, '', '')
    }

    /** The probe's answer that the object is still there: the listing names it. */
    protected static DockerResult present(List<String> args) {
        DockerResult.of(0, args.find {
            it.startsWith('name=')
        }.substring('name='.length()) + '\n', '')
    }

    /** An object stamped by this instance under the fixture epoch, as every creation stamps it. */
    protected static SandboxLifecycleClassification cls(
            String key, ObjectRole role, OwnershipMode mode, String base = key) {
        new SandboxLifecycleClassification(key, base, role, mode, StampFixture.INSTANCE.value(), StampFixture.EPOCH)
    }

    protected static ObjectTiming running(Instant createdAt = OLD, Instant startedAt = OLD) {
        new ObjectTiming(true, createdAt, startedAt, null)
    }

    protected static ObjectTiming stopped(Instant createdAt, Instant finishedAt) {
        new ObjectTiming(false, createdAt, null, finishedAt)
    }

    protected static ListedDockerObject obj(String name = 'n') {
        new ListedDockerObject(name, ObjectKind.CONTAINER, [:])
    }

    protected static ListedDockerObject volume(String name) {
        new ListedDockerObject(name, ObjectKind.VOLUME, [:])
    }

    protected static ListedDockerObject network(String name) {
        new ListedDockerObject(name, ObjectKind.NETWORK, [:])
    }
}
