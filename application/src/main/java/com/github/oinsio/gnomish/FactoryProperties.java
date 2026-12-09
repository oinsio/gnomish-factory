package com.github.oinsio.gnomish;

import com.github.oinsio.gnomish.operatorconfig.ConfigLevel;
import com.github.oinsio.gnomish.operatorconfig.Level;
import java.time.Duration;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/**
 * Immutable typed configuration of a factory instance, bound from the {@code factory.*} external
 * properties via constructor binding (design D4). Validation is plain Java in the
 * {@link FactoryPropertyDefaults} companion, triggered by the canonical constructor — directly
 * spec-able and mutation-testable, no Bean Validation.
 *
 * <p>Implements FR3 of add-project-skeleton.
 *
 * <p>{@code agentCliBinary} is installation-level agent-executor configuration: the CLI binary
 * path. It never lives in the stage manifest (design D7). Implements FR11 of add-agent-executor.
 *
 * <p>{@code instanceName} (renamed from {@code instanceId}, design D5, D6) is the diagnostic
 * "whose machine" half of the minted per-process {@link
 * com.github.oinsio.gnomish.app.port.tracker.InstanceId}; unlike the old {@code instance-id} it
 * defaults rather than fails when unset, since D5 gives it a neutral default (the instance name
 * lands in public issue comments, so a hostname-derived default is rejected — design D6).
 * {@code tracker} carries the abort-backoff policy Duration defaults (design D5, D10).
 *
 * <p>Every component declares where its key may be set with {@link ConfigLevel} (FR6, design D5 of
 * add-project-registry); {@code tracker} is a nested record, so its own components carry the
 * level instead.
 *
 * @param instanceName diagnostic name of this factory instance ({@code factory.instance-name});
 *     defaults to {@code "default"} when unset (design D5 of add-project-registry — the built-in
 *     default lives here, not in a bundled {@code application.yaml}); rejected if explicitly set
 *     to blank
 * @param agentCliBinary path or name of the agent CLI binary ({@code factory.agent-cli-binary});
 *     defaults to {@code "claude"} (resolved from {@code PATH}) when unset
 * @param tracker the tracker abort-backoff policy defaults ({@code factory.tracker.*}); defaults
 *     to {@link Tracker#Tracker(Duration, Duration)}'s own defaults when unset
 * @param check the built-in verdict executors' operator subsections ({@code
 *     factory.check.<built-in>.*}), keyed by built-in name and carried as raw untyped content,
 *     graded at startup by the composition root (task 5.2 of migrate-verify-to-executor-contract);
 *     defaults to an empty map (no built-in connected) when absent
 * @param connections the named per-vendor connection profiles ({@code factory.connections.<name>.*}),
 *     keyed by profile name and carried as raw untyped content, that a port subsection references as
 *     {@code connection: <name>} instead of inlining endpoint and credential-name keys (FR16, design
 *     D8 of add-plugin-architecture); defaults to an empty map (no profile defined) when absent
 * @param gitNetworkTimeout the hard bound on a git command that reaches a remote — {@code fetch},
 *     {@code push}, {@code ls-remote}, {@code clone}, {@code remote update} ({@code
 *     factory.git-network-timeout}); defaults to 5 minutes when unset, rejected when non-positive
 *     (FR5, UX1, design D8 of bound-subprocess-commands); local git commands stay unbounded
 * @param dockerCommandTimeout the hard bound on one {@code docker} management command ({@code
 *     factory.docker-command-timeout}); defaults to 5 minutes when unset, rejected when
 *     non-positive (FR5, UX1, design D8 of bound-subprocess-commands)
 * @param checkCommandTimeout the hard bound on one {@code command} check ({@code
 *     factory.check-command-timeout}); defaults to 30 minutes when unset, rejected when
 *     non-positive — expiry is a quality failure carrying the captured tail (FR5, FR12, UX1,
 *     design D8, D12 of bound-subprocess-commands)
 * @param egress the operator egress block ({@code factory.egress.*}): the {@code sandbox} scope
 *     every box may reach and the {@code in-process} scope the factory process may reach (FR17,
 *     design D16 of migrate-verify-to-executor-contract); defaults to both scopes empty
 * @param providerAccounts the account each executor runs under ({@code
 *     factory.provider-accounts.<executor name>}), as written; graded and defaulted by {@code
 *     ProviderAccounts} (FR12, design D5 of add-subscription-limit-gate); empty when absent
 */
@ConfigurationProperties("factory")
public record FactoryProperties(
        @ConfigLevel(Level.ANY) String instanceName,
        @ConfigLevel(Level.ANY) String agentCliBinary,
        Tracker tracker,
        @ConfigLevel(Level.PROJECT) Map<String, Map<String, Object>> check,
        @ConfigLevel(Level.ANY) Map<String, Map<String, Object>> connections,
        @ConfigLevel(Level.ANY) Duration gitNetworkTimeout,
        @ConfigLevel(Level.HOST) Duration dockerCommandTimeout,
        @ConfigLevel(Level.ANY) Duration checkCommandTimeout,
        EgressProperties egress,
        @ConfigLevel(Level.ANY) Map<String, String> providerAccounts) {

    // Every component is resolved through FactoryPropertyDefaults rather than inline: Spring's
    // reflective constructor binding can pass null for any component despite the compile-time
    // @NullMarked contract (FactoryPropertiesSpec constructs the record with explicit nulls to
    // exercise exactly that path), and PIT's record filter would suppress mutations of logic
    // inlined into a record constructor — the companion keeps the validation in the mutation scope.
    // @ConstructorBinding is required, not decorative: the convenience constructors below make this
    // record's constructors ambiguous to Spring's binder, which then reports "No default constructor
    // found" and fails every context. This names the canonical one as the binding target.
    @ConstructorBinding
    public FactoryProperties(
            @Nullable String instanceName,
            @Nullable String agentCliBinary,
            @Nullable Tracker tracker,
            @Nullable Map<String, Map<String, Object>> check,
            @Nullable Map<String, Map<String, Object>> connections,
            @Nullable Duration gitNetworkTimeout,
            @Nullable Duration dockerCommandTimeout,
            @Nullable Duration checkCommandTimeout,
            @Nullable EgressProperties egress,
            @Nullable Map<String, String> providerAccounts) {
        this.instanceName = FactoryPropertyDefaults.instanceName(instanceName);
        this.agentCliBinary = FactoryPropertyDefaults.agentCliBinary(agentCliBinary);
        this.tracker = FactoryPropertyDefaults.tracker(tracker);
        this.check = FactoryPropertyDefaults.subsections(check);
        this.connections = FactoryPropertyDefaults.subsections(connections);
        this.gitNetworkTimeout = FactoryPropertyDefaults.positiveTimeout(
                gitNetworkTimeout, FactoryPropertyDefaults.DEFAULT_GIT_NETWORK_TIMEOUT, "factory.git-network-timeout");
        this.dockerCommandTimeout = FactoryPropertyDefaults.positiveTimeout(
                dockerCommandTimeout,
                FactoryPropertyDefaults.DEFAULT_DOCKER_COMMAND_TIMEOUT,
                "factory.docker-command-timeout");
        this.checkCommandTimeout = FactoryPropertyDefaults.positiveTimeout(
                checkCommandTimeout,
                FactoryPropertyDefaults.DEFAULT_CHECK_COMMAND_TIMEOUT,
                "factory.check-command-timeout");
        this.egress = egress == null ? EgressProperties.none() : egress;
        this.providerAccounts = FactoryPropertyDefaults.providerAccounts(providerAccounts);
    }

    /** Convenience predating the provider accounts (FR12 of add-subscription-limit-gate): none named. */
    public FactoryProperties(
            @Nullable String instanceName,
            @Nullable String agentCliBinary,
            @Nullable Tracker tracker,
            @Nullable Map<String, Map<String, Object>> check,
            @Nullable Map<String, Map<String, Object>> connections,
            @Nullable Duration gitNetworkTimeout,
            @Nullable Duration dockerCommandTimeout,
            @Nullable Duration checkCommandTimeout,
            @Nullable EgressProperties egress) {
        this(
                instanceName,
                agentCliBinary,
                tracker,
                check,
                connections,
                gitNetworkTimeout,
                dockerCommandTimeout,
                checkCommandTimeout,
                egress,
                null);
    }

    /**
     * Convenience for the callers predating named connection profiles (FR16 of
     * add-plugin-architecture): no profile is defined, so every port subsection declares its
     * connection inline. Property binding ignores this one — {@code @ConstructorBinding} above names
     * the canonical constructor as the binding target, which is exactly why that annotation is
     * needed once a second constructor exists.
     */
    public FactoryProperties(
            @Nullable String instanceName,
            @Nullable String agentCliBinary,
            @Nullable Tracker tracker,
            @Nullable Map<String, Map<String, Object>> check) {
        this(instanceName, agentCliBinary, tracker, check, null);
    }

    /**
     * Convenience for the callers predating the three subprocess deadlines (FR5, design D8 of
     * bound-subprocess-commands): each deadline keeps its documented default. Property binding
     * ignores this one too — see the note on {@code @ConstructorBinding} above.
     */
    public FactoryProperties(
            @Nullable String instanceName,
            @Nullable String agentCliBinary,
            @Nullable Tracker tracker,
            @Nullable Map<String, Map<String, Object>> check,
            @Nullable Map<String, Map<String, Object>> connections) {
        this(instanceName, agentCliBinary, tracker, check, connections, null, null, null, null, null);
    }

    /**
     * The {@code factory.tracker} abort-backoff policy defaults (design D5, D10): shared across
     * instances via {@code .gnomish/config.yaml}'s {@code tracker.abort-threshold}, but the
     * backoff Duration pair is factory-instance-level tempo, hence bound here rather than on
     * {@link com.github.oinsio.gnomish.domain.pipeline.TrackerConfig}.
     *
     * @param abortBackoffBase the backoff base for a single abort ({@code
     *     factory.tracker.abort-backoff-base}); defaults to {@code 2m} when unset, mirroring
     *     {@link com.github.oinsio.gnomish.app.take.BackoffPolicy#DEFAULT_BASE} (kept as a
     *     separate literal here — {@code app.take} may not be referenced from this root package,
     *     process-invariants module-boundary rule — so the two defaults must be kept in sync by
     *     hand)
     * @param abortBackoffCap the maximum backoff delay ({@code factory.tracker.abort-backoff-cap});
     *     defaults to {@code 1h} when unset, mirroring {@link
     *     com.github.oinsio.gnomish.app.take.BackoffPolicy#DEFAULT_CAP} (same hand-sync note)
     */
    public record Tracker(
            @ConfigLevel(Level.ANY) Duration abortBackoffBase,
            @ConfigLevel(Level.ANY) Duration abortBackoffCap) {

        private static final Duration DEFAULT_ABORT_BACKOFF_BASE = Duration.ofMinutes(2);
        private static final Duration DEFAULT_ABORT_BACKOFF_CAP = Duration.ofHours(1);

        public Tracker(@Nullable Duration abortBackoffBase, @Nullable Duration abortBackoffCap) {
            this.abortBackoffBase = abortBackoffBase == null ? DEFAULT_ABORT_BACKOFF_BASE : abortBackoffBase;
            this.abortBackoffCap = abortBackoffCap == null ? DEFAULT_ABORT_BACKOFF_CAP : abortBackoffCap;
        }
    }
}
