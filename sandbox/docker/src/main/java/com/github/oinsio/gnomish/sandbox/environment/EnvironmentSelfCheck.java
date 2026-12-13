package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.domain.engine.port.Sleeper;
import com.github.oinsio.gnomish.sandbox.CapabilityPassport;
import com.github.oinsio.gnomish.sandbox.CapturedExec;
import com.github.oinsio.gnomish.sandbox.ExecCommand;
import com.github.oinsio.gnomish.sandbox.ExecHandle;
import com.github.oinsio.gnomish.sandbox.IsolationLevel;
import com.github.oinsio.gnomish.sandbox.StderrPolicy;
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment;
import com.github.oinsio.gnomish.untrustedtext.UntrustedParser;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The mandatory fail-closed self-check of a materialized sandboxed environment
 * (FR8, design D5), run before the first gnome-product process — round boxes
 * and fresh-box verification/judge boxes alike. The network probes run inside
 * the box via {@code exec()} (they need the box's own viewpoint); the isolation
 * assertion reads the runtime's authoritative metadata ({@code docker inspect})
 * — the "vz silently fell back to QEMU" class is invisible from inside.
 *
 * <p>Probes, in order: the guard is running (restarted if not, NFR-R1); the
 * in-box process user is non-root (the identity every channel write and the
 * snapshot commit run under, the property design D16 rests on — a root-default
 * image would silently write cage surfaces as root); direct egress bypassing the
 * proxy fails; a non-allowlisted destination via the guard is denied with the
 * guard's 403, and that refusal's own record is read back from the guard log (design D6
 * of fix-egress-denial-channel); an allowlisted destination via the guard passes (skipped when the
 * allowlist names no dialable host — default-deny with nothing allowed has
 * nothing to prove); the task network is {@code --internal} and the container
 * runs under the configured runtime, matching the adapter passport. Any failed
 * probe throws {@link SelfCheckFailedException} naming it
 * (UX2) — an infrastructure failure: the environment is rejected and no
 * gnome-product process executes in it. Probe results are logged (NFR-O1).
 *
 * <p>The probes use {@code curl}, which the sandbox image MUST provide — the
 * reference image recipe (task 9.1) bakes it; a missing binary fails the
 * self-check, which is the correct fail-closed reading of an image that cannot
 * be probed.
 *
 * <p>Implements FR8, NFR-O1, NFR-R1, UX2 of add-sandbox-core.
 */
@UntrustedParser
public final class EnvironmentSelfCheck {

    /**
     * The non-allowlisted probe destination: an RFC 2606 {@code .invalid} name,
     * denied by the guard's allowlist check before any resolution is attempted.
     */
    public static final String DENIED_PROBE_HOST = EgressSelfCheckProbes.DENIED_PROBE_HOST;

    private static final Logger log = LoggerFactory.getLogger(EnvironmentSelfCheck.class);

    private final TaskExecutionEnvironment environment;
    private final EgressGuard guard;
    private final DockerCli docker;
    private final BoxNameCell name;
    private final String expectedRuntime;
    private final EgressSelfCheckProbes probes;

    /**
     * @param environment     the materialized environment under check; probes run through its exec seam
     * @param guard           this environment's egress guard; never null
     * @param docker          the docker subprocess seam for the isolation metadata reads; never null
     * @param name            the cell naming the box under check (design D12 of
     *     harden-verification-integrity); never null
     * @param expectedRuntime the configured {@code factory.sandbox.runtime} the container must run under
     * @param allowlist       the operator egress allowlist; never null, may be empty
     * @param sleeper         the pause seam of the guard-readiness retry and of the probe record's
     *     read-back; never null
     */
    EnvironmentSelfCheck(
            TaskExecutionEnvironment environment,
            EgressGuard guard,
            DockerCli docker,
            BoxNameCell name,
            String expectedRuntime,
            List<String> allowlist,
            Sleeper sleeper) {
        this.environment = environment;
        this.guard = guard;
        this.docker = docker;
        this.name = name;
        this.expectedRuntime = expectedRuntime;
        this.probes = new EgressSelfCheckProbes(
                environment,
                guard,
                name.environmentKey(),
                List.copyOf(allowlist),
                new ProbeRecordReadBack(new GuardRecords(docker), name, sleeper),
                sleeper);
    }

    /**
     * Runs every probe, in order, failing fast on the first mismatch.
     *
     * @throws SelfCheckFailedException   on the first failed probe, naming it (UX2)
     * @throws GuardUnavailableException  if the guard cannot be brought up (NFR-R1)
     * @throws DockerUnavailableException if the runtime itself is unreachable
     */
    public void verify() {
        guard.ensureRunning();
        // FR12 of harden-logging-observability: each probe's own pass is per-item detail at DEBUG,
        // and what it established rides into the single INFO below — so a healthy box costs the
        // operator one line that still says what was actually verified, not five that repeat it.
        List<String> established = List.of(
                probeRunsAsNonRoot(),
                probes.probeDirectEgressFails(),
                probes.probeDeniedHostRefused(),
                probes.probeAllowlistedPasses(),
                probeIsolationMatchesPassport());
        log.info("environment self-check passed for {}: {}", name.environmentKey(), String.join("; ", established));
    }

    /**
     * The in-box process user must be non-root: channel writes and the snapshot
     * commit inherit this image-default identity, and design D16 depends on it
     * being the unprivileged gnome so symlinks cannot redirect a factory write
     * onto a root-owned cage config. A root {@code id -u} of {@code 0}, or an
     * {@code id} that cannot run at all, fails closed (FR8, D16).
     */
    private String probeRunsAsNonRoot() {
        ExecHandle handle = environment.exec(new ExecCommand(List.of("id", "-u"), Map.of(), null, StderrPolicy.MERGED));
        CapturedExec probe = EgressSelfCheckProbes.capture(handle, "self-check probe non-root");
        UntrustedText output = probe.output();
        int exitCode = probe.exitCode();
        if (exitCode != 0) {
            throw new SelfCheckFailedException(
                    "non-root", "could not read the in-box uid: exit " + exitCode + ", output", output);
        }
        // @UntrustedParser warrant (design D11): what leaves here is a boolean — is the in-box uid
        //     zero — and the uid itself travels on as the carrier, rendered by its log exit.
        if ("0".equals(output.forParsing().strip())) {
            throw new SelfCheckFailedException(
                    "non-root", "the in-box user is root (uid 0); D16 requires a non-root image user");
        }
        log.debug("self-check probe non-root passed for {}: in-box uid {}", name.environmentKey(), output.forLog());
        return "in-box uid " + output;
    }

    /**
     * The isolation in effect must match the passport: internal network, configured runtime (FR8, D5).
     */
    private String probeIsolationMatchesPassport() {
        CapabilityPassport passport = environment.passport();
        if (passport.isolation() != IsolationLevel.CONTAINER || !passport.egressControlled()) {
            throw new SelfCheckFailedException(
                    "isolation", "passport does not declare guarded container isolation: " + passport);
        }
        // @UntrustedParser warrant (design D11): both inspect answers leave as booleans — is the
        //     network internal, is the runtime the configured one — and the values themselves
        //     travel on as carriers, rendered by their own log exit.
        UntrustedText internal =
                docker.run(GuardCommands.inspectNetworkInternal(name.name())).stdout();
        if (!"true".equals(internal.forParsing().strip())) {
            throw new SelfCheckFailedException("isolation", "task network is not internal-only, Internal", internal);
        }
        UntrustedText runtime =
                docker.run(GuardCommands.inspectRuntime(name.name())).stdout();
        if (!expectedRuntime.equals(runtime.forParsing().strip())) {
            throw new SelfCheckFailedException(
                    "isolation", "expected container runtime '" + expectedRuntime + "', got", runtime);
        }
        log.debug(
                "self-check probe isolation passed for {}: internal network, runtime {}",
                name.environmentKey(),
                runtime.forLog());
        return "internal network, runtime " + runtime;
    }
}
