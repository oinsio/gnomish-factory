package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdict
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdictListener
import java.time.Duration
import java.time.Instant
import spock.lang.Specification

/**
 * The shared fixture of the {@link SandboxLifecycleSweep} specs: one clock instant, one set of
 * thresholds, the recording/mock collaborators, and the docker-result builders every scenario
 * scripts against. Split out so {@code SandboxLifecycleSweepSpec} (single-identity scope) and
 * {@code SandboxLifecycleLegacyScopeSpec} (scope widening) share one definition instead of two
 * drifting copies.
 */
abstract class SandboxLifecycleSweepSpecBase extends Specification {

    static final Instant NOW = Instant.parse('2026-08-07T12:00:00Z')
    static final Instant OLD = NOW - Duration.ofDays(30)
    static final def THRESHOLDS = new SandboxLifecycleThresholds(
    Duration.ofMinutes(5), Duration.ofDays(7), Duration.ofHours(24))

    def docker = new RecordingDockerCli()
    /** Every box of a key the pass disposes is gone unless a feature answers otherwise (D22). */
    def disposal = Mock(KeyDisposal, defaultResponse: GoneDisposalResponse.INSTANCE)
    def verdicts = []
    SweepVerdictListener listener = { SweepVerdict v -> verdicts << v }
    def sweep = new SandboxLifecycleSweep(docker, disposal, listener)

    protected static DockerResult ok(String stdout) {
        DockerResult.of(0, stdout, '')
    }

    protected static DockerResult gone() {
        DockerResult.of(1, '', 'Error: No such object')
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
}
