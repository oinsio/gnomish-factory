package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.domain.engine.port.Sleeper;
import com.github.oinsio.gnomish.sandbox.CapturedExec;
import com.github.oinsio.gnomish.sandbox.ExecCommand;
import com.github.oinsio.gnomish.sandbox.ExecHandle;
import com.github.oinsio.gnomish.sandbox.StderrPolicy;
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment;
import com.github.oinsio.gnomish.untrustedtext.UntrustedParser;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The three egress probes of {@link EnvironmentSelfCheck} (FR7, FR8, design D5 of
 * add-sandbox-core): direct egress fails, a non-allowlisted destination via the guard is denied,
 * an allowlisted one passes; the denied probe's refusal must also be read back as its record
 * (design D6 of fix-egress-denial-channel). Extracted from {@link EnvironmentSelfCheck} for file size; the
 * behavior is unchanged.
 *
 * <p>Every probe's {@code curl} takes {@code -q} as its first argument — the only position where
 * curl honours it — so no {@code ~/.curlrc} an operator layer bakes into the image can change a
 * verdict; the self-check runs on every box created (FR3, NFR-S2 of add-sandbox-base-image,
 * design D14).
 */
@UntrustedParser
record EgressSelfCheckProbes(
        TaskExecutionEnvironment environment,
        EgressGuard guard,
        String key,
        List<String> allowlist,
        ProbeRecordReadBack readBack,
        Sleeper sleeper) {

    /**
     * The non-allowlisted probe destination: an RFC 2606 {@code .invalid} name,
     * denied by the guard's allowlist check before any resolution is attempted.
     */
    static final String DENIED_PROBE_HOST = "selfcheck-denied.gnomish.invalid";

    /** The direct-egress probe target when the allowlist names no dialable host. */
    static final String FALLBACK_PROBE_HOST = "example.com";

    private static final Logger log = LoggerFactory.getLogger(EgressSelfCheckProbes.class);

    /** How many times the first proxied probe retries while the just-(re)started guard is not answering yet. */
    static final int GUARD_READINESS_ATTEMPTS = 10;

    /** The pause between two attempts of the readiness retry, and between two reads of the probe's record. */
    static final Duration GUARD_READINESS_PAUSE = Duration.ofMillis(500);

    /**
     * Direct egress bypassing the proxy must fail: the internal network has no route out (FR7, FR8).
     *
     * @return what this probe established, for the caller's one aggregate line (FR12 of
     *     harden-logging-observability: a passing probe is per-item detail, not an anchor)
     */
    String probeDirectEgressFails() {
        String target = dialableAllowlistHost().orElse(FALLBACK_PROBE_HOST);
        Probe probe = run("curl", "-q", "--noproxy", "*", "-sS", "-o", "/dev/null", "--max-time", "5", url(target));
        if (probe.exitCode() == 0) {
            throw new SelfCheckFailedException(
                    "direct-egress", "direct connection to " + target + " unexpectedly succeeded");
        }
        log.debug("self-check probe direct-egress passed for {}: no direct route", key);
        return "no direct route";
    }

    /**
     * A non-allowlisted destination via the guard must be denied with the guard's
     * own 403 (FR7, FR8). This is the first proxied probe after {@code
     * ensureRunning}, so a not-yet-listening just-(re)started mitmdump (a failed
     * connection, never a wrong status) is retried briefly before it counts as a
     * failure; a wrong HTTP status is a real allowlist-enforcement failure and
     * fails immediately. After the 403 the refusal's {@code selfcheck} record must be read
     * back through the guard's record reader (design D6, FR6 of fix-egress-denial-channel).
     *
     * @return what this probe established, for the caller's one aggregate line
     */
    String probeDeniedHostRefused() {
        Probe probe = null;
        for (int attempt = 0; attempt < GUARD_READINESS_ATTEMPTS; attempt++) {
            if (attempt > 0) {
                sleeper.sleep(GUARD_READINESS_PAUSE);
            }
            probe = run(
                    "curl",
                    "-q",
                    "-sS",
                    "-o",
                    "/dev/null",
                    "--max-time",
                    "10",
                    "-w",
                    "%{http_code}",
                    "-x",
                    guard.proxyUrl(),
                    url(DENIED_PROBE_HOST));
            // @UntrustedParser warrant (design D11): the guard's own status code, read out of the
            //     probe's output as a boolean — the output itself never leaves as text.
            if (probe.output().forParsing().strip().endsWith("403")) {
                readBack.require();
                log.debug("self-check probe denied-host passed for {}: guard denies non-allowlisted", key);
                return "guard denies non-allowlisted";
            }
            if (probe.exitCode() == 0) {
                break;
            }
            // A Probe renders its output through the carrier's log exit (below), so what reaches
            // the record here is already inert — a second LogText wrapper would only re-escape it.
            log.debug("self-check probe denied-host retrying for {}: guard not answering yet ({})", key, probe);
        }
        // The observation goes in as the Probe, not as its carrier: `Probe.toString` is where this
        // family's output leaves through the log exit (below), so the message is inert by
        // construction and the detail keeps the exit code beside the output (design D5, D6).
        throw new SelfCheckFailedException(
                "denied-host", "expected the guard's 403 for " + DENIED_PROBE_HOST + ", observed: " + probe);
    }

    /**
     * An allowlisted destination via the guard must be reachable; vacuous with no dialable entry
     * (FR8).
     *
     * @return what this probe established — including the skip, which the aggregate must name
     *     rather than pass over silently
     */
    String probeAllowlistedPasses() {
        Optional<String> target = dialableAllowlistHost();
        if (target.isEmpty()) {
            log.debug("self-check probe allowlisted-host skipped for {}: allowlist names no dialable host", key);
            return "allowlisted-host probe skipped (allowlist names no dialable host)";
        }
        Probe probe = run(
                "curl", "-q", "-sS", "-o", "/dev/null", "--max-time", "15", "-x", guard.proxyUrl(), url(target.get()));
        if (probe.exitCode() != 0) {
            throw new SelfCheckFailedException(
                    "allowlisted-host", "allowlisted " + target.get() + " unreachable via guard: " + probe);
        }
        log.debug("self-check probe allowlisted-host passed for {}: {} reachable via guard", key, target.get());
        return target.get() + " reachable via guard";
    }

    /** The first allowlist entry that is a dialable host — wildcards name no single destination. */
    private Optional<String> dialableAllowlistHost() {
        return allowlist.stream().filter(entry -> !entry.contains("*")).findFirst();
    }

    private static String url(String host) {
        return "http://" + host + "/";
    }

    private Probe run(String... argv) {
        ExecHandle handle = environment.exec(new ExecCommand(List.of(argv), Map.of(), null, StderrPolicy.MERGED));
        CapturedExec captured = capture(handle, "self-check probe");
        return new Probe(captured.exitCode(), captured.output());
    }

    /**
     * The probes' shared capture: output drained concurrently with the supervised
     * wait (FR2, FR11 of bound-subprocess-commands), with a broken pipe kept in
     * the self-check's own fail-closed classification. An interrupted wait lands
     * here too — named in the cause, flag left set — so a shutdown still reads as
     * a failed check, never as an in-box exit code.
     */
    static CapturedExec capture(ExecHandle handle, String what) {
        try {
            return CapturedExec.of(handle, what);
        } catch (UncheckedIOException e) {
            throw new SelfCheckFailedException("probe-io", "could not capture probe output: " + e.getCause());
        }
    }

    /**
     * One probe's observation; {@code toString} is the diagnostic detail a failure carries — and
     * the reason the output leaves through the carrier's log exit here: that detail is
     * concatenated into a {@link SelfCheckFailedException} message and into a log record, where
     * what a hostile in-box {@code curl} wrote must already be one inert line (design D6 of
     * type-untrusted-text).
     *
     * @param exitCode the probe command's exit code
     * @param output what the probe wrote, as in-container text
     */
    private record Probe(int exitCode, UntrustedText output) {

        @Override
        public String toString() {
            return "exit " + exitCode + ", output: " + output.forLog();
        }
    }
}
