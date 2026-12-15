package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.buildchecks.atomicwrite.NonAtomicWrite;
import com.github.oinsio.gnomish.httpegress.EgressEntries;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Renders the egress guard's factory-private configuration (design D4, FR7):
 * the mitmproxy addon script ({@link GuardAddon}, a constant, never assembled from data) and the
 * operator allowlist as a JSON file the addon reads at startup, beside the
 * addon's settings (the probe host and the denial cap, design D9 of
 * fix-egress-denial-channel). All three land in a factory-owned directory mounted read-only into the guard container only; the
 * task container never sees them (NFR-S2).
 *
 * <p>The addon itself — what it enforces, the records it writes, and its matcher kept in sync
 * with {@link EgressEntries} — is {@link GuardAddon}; this class writes it beside its two data
 * files.
 *
 * <p>Allowlist entries are the {@code sandbox} subset of the one egress grammar
 * ({@link EgressEntries#isSandboxEntry}): exact host names, IP literals, or
 * {@code *.suffix} wildcards, matched case-insensitively against the destination
 * host (never the port). Entries are validated against that grammar so a config
 * typo cannot smuggle syntax into the rendered JSON, and a CIDR block or a class
 * word — which the addon cannot match — is refused rather than rendered.
 *
 * <p>Implements FR7, NFR-O1, NFR-S2 of add-sandbox-core; FR17 of
 * migrate-verify-to-executor-contract; FR5, FR8 of fix-egress-denial-channel.
 */
@NonAtomicWrite("factory-private guard configuration mounted read-only into a container that is started"
        + " only after render() returns; no factory instance ever reads it back as durable state, so a torn"
        + " read has no reader to mislead.")
final class EgressGuardConfig {

    /** The addon script's file name under the guard's config mount. */
    static final String SCRIPT_FILE = "guard.py";

    /** The allowlist's file name under the guard's config mount. */
    static final String ALLOWLIST_FILE = "allowlist.json";

    /**
     * The addon's settings file name under the guard's config mount: its two parameters, rendered
     * here so no second spelling lives in the Python text (design D9 of fix-egress-denial-channel).
     */
    static final String SETTINGS_FILE = "settings.json";

    /**
     * The most {@code deny} records the addon writes per guard start before it counts the rest as
     * suppressed (design D7 of fix-egress-denial-channel; FR8). The one spelling of the cap; the
     * addon reads it from {@link #SETTINGS_FILE}.
     */
    static final int DENIAL_CAP = 200;

    private EgressGuardConfig() {}

    /**
     * Writes the addon script, the rendered allowlist and the addon's settings into {@code configDir}
     * (created if absent), overwriting stale content — rendering is idempotent
     * and the directory carries no other state.
     *
     * @param configDir the factory-private directory mounted read-only into the guard
     * @param allowlist the box's admitted names: {@code factory.egress.sandbox} and the law's
     *     executor egress
     */
    static void render(Path configDir, List<String> allowlist) {
        try {
            Files.createDirectories(configDir);
            Files.writeString(configDir.resolve(SCRIPT_FILE), GuardAddon.SCRIPT, StandardCharsets.UTF_8);
            Files.writeString(configDir.resolve(ALLOWLIST_FILE), allowlistJson(allowlist), StandardCharsets.UTF_8);
            Files.writeString(configDir.resolve(SETTINGS_FILE), settingsJson(), StandardCharsets.UTF_8);
            // The guard container's non-root user must read the read-only mount whatever uid it
            // maps to; nothing here is secret (NFR-S1 secrets never enter guard config).
            worldReadable(configDir, "rwxr-xr-x");
            worldReadable(configDir.resolve(SCRIPT_FILE), "rw-r--r--");
            worldReadable(configDir.resolve(ALLOWLIST_FILE), "rw-r--r--");
            worldReadable(configDir.resolve(SETTINGS_FILE), "rw-r--r--");
        } catch (IOException e) {
            throw new UncheckedIOException("could not render egress guard config into " + configDir, e);
        }
    }

    private static void worldReadable(Path path, String permissions) throws IOException {
        try {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(permissions));
        } catch (UnsupportedOperationException e) {
            // Non-POSIX filesystem: container bind mounts are a POSIX concern; nothing to relax.
        }
    }

    /**
     * The allowlist as the JSON array the addon reads: entries validated,
     * lower-cased, in operator order. The validated grammar contains nothing
     * JSON-active, so plain quoting is exact.
     *
     * @param allowlist the operator allowlist entries
     * @return the rendered JSON array
     * @throws IllegalArgumentException if an entry is outside the {@code sandbox} subset
     */
    static String allowlistJson(List<String> allowlist) {
        return allowlist.stream()
                .map(EgressGuardConfig::validated)
                .map(entry -> '"' + entry + '"')
                .collect(Collectors.joining(",", "[", "]"));
    }

    /**
     * The addon's settings as the JSON object it reads: the self-check's denied probe host, which
     * the addon types as {@code selfcheck} once per start, and the denial cap (design D6, D7, D9 of
     * fix-egress-denial-channel; FR5, FR8). Both values are factory constants with nothing
     * JSON-active in them, so plain quoting is exact.
     *
     * @return the rendered JSON object
     */
    static String settingsJson() {
        return "{\"probeHost\":\"" + EgressSelfCheckProbes.DENIED_PROBE_HOST + "\",\"denialCap\":" + DENIAL_CAP + "}";
    }

    private static String validated(String entry) {
        if (!EgressEntries.isSandboxEntry(entry)) {
            throw new IllegalArgumentException(
                    "box egress entry is not an exact host, an IP literal or a *.suffix wildcard: '" + entry + "'");
        }
        return EgressEntries.normalized(entry);
    }
}
