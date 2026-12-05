package com.github.oinsio.gnomish.sandbox;

import com.github.oinsio.gnomish.DoNotMutate;
import com.github.oinsio.gnomish.domain.engine.port.DiskThresholds;
import com.github.oinsio.gnomish.operatorconfig.ConfigLevel;
import com.github.oinsio.gnomish.operatorconfig.Level;
import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Immutable typed configuration of the container adapter, bound from the {@code factory.sandbox.*} external
 * properties via constructor binding, mirroring {@code FactoryProperties} (design D2, D7). Kept as an independent
 * top-level {@code @ConfigurationProperties} record rather than nested inside {@code FactoryProperties} so neither
 * file grows past the {@code process-invariants.md} file-size target; {@code @ConfigurationPropertiesScan} on the
 * bootstrap application class picks it up automatically — this package is below it in the scan tree.
 *
 * <p>These are the operator-owned installation knobs the container adapter and the egress guard consume — the repo
 * never sets any of them (adapter binding and every weakening are operator-only, FR14). Concrete image, runtime,
 * limits, and passthrough values are the container adapter's (task group 4) and the guard's (task group 6) concern;
 * this record only carries them, typed.
 *
 * <p>Every component declares where its key may be set with {@link ConfigLevel} (design D5 of add-project-registry):
 * the image and the env passthrough widen or select the sandbox, so they are {@link Level#SANDBOX_BOUNDARY} keys read
 * from the project's own file alone (the box's egress grant is the {@code sandbox} scope of the operator egress
 * block, {@link SandboxEgress}: design D16 of migrate-verify-to-executor-contract); the daemon-facing knobs describe
 * the host; {@code limits} is a nested record whose own components carry the level.
 *
 * <p>Implements FR3, FR7, FR9, FR10 of add-sandbox-core; FR6, NFR-S1 of add-project-registry.
 *
 * @param image the operator-supplied container image ({@code
 *     factory.sandbox.image}); {@code null} when unset — required only when a
 *     stage actually binds the container adapter, validated at container-adapter
 *     construction (task group 4), never here (FR3)
 * @param runtime the {@code --runtime} knob ({@code factory.sandbox.runtime});
 *     defaults to {@code "runc"} when unset so a Linux operator can switch to
 *     sysbox/gVisor without adapter changes (design D2); rejected if blank
 * @param guardImage the egress-guard proxy image ({@code
 *     factory.sandbox.guard-image}) the factory runs mitmdump from (design D4,
 *     FR7); defaults to the pinned-major official image when unset; rejected if
 *     blank
 * @param limits the resource limits ({@code factory.sandbox.limits.*}); defaults
 *     to {@link ResourceLimits#defaults()} when unset (FR10)
 * @param envPassthrough the exact names of environment variables passed through
 *     to child processes ({@code factory.sandbox.env-passthrough}), values read
 *     live from the factory environment at exec time (design D6, FR9); defaults
 *     to an empty list when unset. Credential names are refused at the
 *     allowlist-construction seam ({@code ChildEnvAllowlist}), never in this
 *     carrier
 * @param enforceDiskQuota whether the container adapter adds {@code
 *     --storage-opt size=} at container creation ({@code
 *     factory.sandbox.enforce-disk-quota}, FR10); opt-in — the flag needs a
 *     quota-capable storage driver (overlay2 on xfs with {@code pquota}) most
 *     daemons lack, so defaulting it on would fail every container start
 * @param projectId the explicit project-identity override ({@code
 *     factory.sandbox.project-id}, design D5 of add-serve-sandbox-lifecycle);
 *     {@code null} when unset — {@code ProjectIdentity} then derives it from
 *     the clone's {@code origin} remote URL instead; rejected if blank
 * @param minimumAge the sweep-lifecycle minimum object age ({@code
 *     factory.sandbox.minimum-age}, `sandbox-lifecycle` "Minimum object age protection" of
 *     add-serve-sandbox-lifecycle); defaults to {@code 2m} when unset; rejected if non-positive
 * @param keptReapAge the aged-reaper threshold for kept environments ({@code
 *     factory.sandbox.kept-reap-age}, FR5 of add-serve-sandbox-lifecycle); defaults to {@code 7d}
 *     when unset; rejected if non-positive
 * @param manualRunningStopAge the manual-mode running-stop threshold ({@code
 *     factory.sandbox.manual-running-stop-age}, FR7 of add-serve-sandbox-lifecycle); defaults to
 *     {@code 24h} when unset; rejected if non-positive
 * @param runtimeFreeBytesPercent the share of the container runtime's bytes that must stay free
 *     before a box is created ({@code factory.sandbox.runtime-free-bytes-percent}, design D17 of
 *     harden-verification-integrity); defaults to {@code 10} when unset; rejected outside 0 to 100
 * @param runtimeFreeInodesPercent the share of its inodes that must stay free ({@code
 *     factory.sandbox.runtime-free-inodes-percent}); defaults to {@code 5}; rejected outside 0 to 100
 */
@ConfigurationProperties("factory.sandbox")
public record SandboxProperties(
        @ConfigLevel(Level.SANDBOX_BOUNDARY) @Nullable String image,
        @ConfigLevel(Level.HOST) String runtime,
        @ConfigLevel(Level.HOST) String guardImage,
        ResourceLimits limits,
        @ConfigLevel(Level.SANDBOX_BOUNDARY) List<String> envPassthrough,
        @ConfigLevel(Level.HOST) boolean enforceDiskQuota,
        @ConfigLevel(Level.PROJECT) @Nullable String projectId,
        @ConfigLevel(Level.HOST) Duration minimumAge,
        @ConfigLevel(Level.HOST) Duration keptReapAge,
        @ConfigLevel(Level.HOST) Duration manualRunningStopAge,
        @ConfigLevel(Level.HOST) Integer runtimeFreeBytesPercent,
        @ConfigLevel(Level.HOST) Integer runtimeFreeInodesPercent) {

    private static final String DEFAULT_RUNTIME = "runc";
    private static final Duration DEFAULT_MINIMUM_AGE = Duration.ofMinutes(2);
    private static final Duration DEFAULT_KEPT_REAP_AGE = Duration.ofDays(7);
    private static final Duration DEFAULT_MANUAL_RUNNING_STOP_AGE = Duration.ofHours(24);

    /**
     * The official mitmproxy image pinned to its current major, so change B's TLS
     * opening is a mode switch on the same tool (design D4); operators override
     * via {@code factory.sandbox.guard-image} (e.g. a private mirror).
     */
    static final String DEFAULT_GUARD_IMAGE = "mitmproxy/mitmproxy:12";

    // Every component but image is defaulted rather than left null: Spring's reflective constructor
    // binding can pass null for an unset property despite this package's @NullMarked contract, and
    // SandboxPropertiesSpec constructs this record with explicit nulls to exercise exactly that path.
    // image stays @Nullable by design — "unset" is a legitimate state (host-only installs).
    public SandboxProperties(
            @Nullable String image,
            @Nullable String runtime,
            @Nullable String guardImage,
            @Nullable ResourceLimits limits,
            @Nullable List<String> envPassthrough,
            boolean enforceDiskQuota,
            @Nullable String projectId,
            @Nullable Duration minimumAge,
            @Nullable Duration keptReapAge,
            @Nullable Duration manualRunningStopAge,
            @Nullable Integer runtimeFreeBytesPercent,
            @Nullable Integer runtimeFreeInodesPercent) {
        this.image = image;
        this.runtime = defaulted(runtime, DEFAULT_RUNTIME, "factory.sandbox.runtime");
        this.guardImage = defaulted(guardImage, DEFAULT_GUARD_IMAGE, "factory.sandbox.guard-image");
        this.limits = limits == null ? ResourceLimits.defaults() : limits;
        this.envPassthrough = envPassthrough == null ? List.of() : List.copyOf(envPassthrough);
        this.enforceDiskQuota = enforceDiskQuota;
        if (projectId != null && projectId.isBlank()) {
            throw new IllegalArgumentException("factory.sandbox.project-id must not be blank");
        }
        this.projectId = projectId;
        this.minimumAge = defaultedDuration(minimumAge, DEFAULT_MINIMUM_AGE, "factory.sandbox.minimum-age");
        this.keptReapAge = defaultedDuration(keptReapAge, DEFAULT_KEPT_REAP_AGE, "factory.sandbox.kept-reap-age");
        this.manualRunningStopAge = defaultedDuration(
                manualRunningStopAge, DEFAULT_MANUAL_RUNNING_STOP_AGE, "factory.sandbox.manual-running-stop-age");
        this.runtimeFreeBytesPercent =
                runtimeFreeBytesPercent == null ? DiskThresholds.DEFAULTS.freeBytesPercent() : runtimeFreeBytesPercent;
        this.runtimeFreeInodesPercent = runtimeFreeInodesPercent == null
                ? DiskThresholds.DEFAULTS.freeInodesPercent()
                : runtimeFreeInodesPercent;
        diskThresholds();
    }

    /**
     * The container runtime's free-space thresholds (design D17 of harden-verification-integrity).
     *
     * @return the thresholds the two keys name; never null
     * @throws IllegalArgumentException when a key lies outside 0 to 100, naming the keys
     */
    public DiskThresholds diskThresholds() {
        try {
            return new DiskThresholds(runtimeFreeBytesPercent, runtimeFreeInodesPercent);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "factory.sandbox.runtime-free-bytes-percent and runtime-free-inodes-percent must be from 0 to 100",
                    e);
        }
    }

    /**
     * Resolves the unset case to {@code fallback}; an explicit non-positive duration is a
     * configuration mistake and is rejected naming the property. Same PIT record-constructor
     * rationale and {@code @DoNotMutate} exception as {@link #defaulted}.
     */
    @DoNotMutate
    private static Duration defaultedDuration(@Nullable Duration value, Duration fallback, String property) {
        if (value == null) {
            return fallback;
        }
        if (value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(property + " must be positive");
        }
        return value;
    }

    /**
     * Resolves the unset case to {@code fallback} (design D2, D4); a value
     * explicitly set to blank is a configuration mistake and is rejected naming
     * the property. Kept as an explicit method rather than inline in the compact
     * constructor: PIT's record filter suppresses all mutations inside a record's
     * canonical constructor, which would silently exempt the validation from the
     * mutation gate.
     *
     * <p>PIT M4 documented exception (build.gradle has the full rationale):
     * {@code @DoNotMutate} because PIT's Gregor engine crashes its own minion JVM
     * (RUN_ERROR, not a real test gap) mutating some bytecode shapes of this
     * record's private static methods on JDK 17+ (hcoles/pitest#1285, a JVMTI
     * RedefineClasses restriction on NestHost/NestMembers/Record attributes).
     * Otherwise fully covered by SandboxPropertiesSpec (defaults, overrides, and
     * both blank-rejection legs).
     */
    @DoNotMutate
    private static String defaulted(@Nullable String value, String fallback, String property) {
        if (value == null) {
            return fallback;
        }
        if (value.isBlank()) {
            throw new IllegalArgumentException(property + " must not be blank");
        }
        return value;
    }
}
