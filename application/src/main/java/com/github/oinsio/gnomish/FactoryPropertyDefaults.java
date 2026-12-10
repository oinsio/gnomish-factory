package com.github.oinsio.gnomish;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The defaulting and validation companion of {@link FactoryProperties}: one static resolver per
 * record component, each turning "unset" into the documented default and an invalid explicit value
 * into a startup error naming the external property. Kept outside the record deliberately — PIT's
 * record filter suppresses all mutations inside a record's canonical constructor, which would
 * silently exempt this validation logic from the 100% mutation gate (FR6 of add-project-skeleton);
 * a plain class keeps every branch in the mutation scope.
 *
 * <p>Every parameter is {@code @Nullable} because Spring's reflective constructor binding can pass
 * null for any component despite this package's {@code @NullMarked} default.
 *
 * <p>Implements FR3 of add-project-skeleton; FR11 of add-agent-executor; FR5 of
 * bound-subprocess-commands.
 */
final class FactoryPropertyDefaults {

    static final String DEFAULT_INSTANCE_NAME = "default";
    static final String DEFAULT_AGENT_CLI_BINARY = "claude";
    // The three subprocess deadlines of bound-subprocess-commands (design D8). Each mirrors the
    // adapter-side constant that documents the same value for the no-argument construction path
    // (GitProcessRunner.DEFAULT_NETWORK_TIMEOUT, DockerCli.DEFAULT_COMMAND_TIMEOUT,
    // CommandProcessRunner.DEFAULT_CHECK_TIMEOUT); those live in other modules that this root
    // package may not reference (process-invariants module-boundary rule), so the pairs are kept
    // in sync by hand, exactly as the tracker backoff defaults are.
    static final Duration DEFAULT_GIT_NETWORK_TIMEOUT = Duration.ofMinutes(5);
    static final Duration DEFAULT_DOCKER_COMMAND_TIMEOUT = Duration.ofMinutes(5);
    static final Duration DEFAULT_CHECK_COMMAND_TIMEOUT = Duration.ofMinutes(30);

    private FactoryPropertyDefaults() {}

    /**
     * Resolves the unset case to the neutral {@code default} (design D5, D6; the value is design D5
     * of add-project-registry, where the instance name is scoped by its project); a
     * value explicitly set to blank (e.g. {@code factory.instance-name=""}) is still rejected —
     * that is a configuration mistake, not "unset".
     */
    static String instanceName(@Nullable String instanceName) {
        if (instanceName == null) {
            return DEFAULT_INSTANCE_NAME;
        }
        if (instanceName.isBlank()) {
            throw new IllegalArgumentException("factory.instance-name must not be blank");
        }
        return instanceName;
    }

    /** Resolves the unset case to the {@code claude}-on-PATH default (design D7). */
    static String agentCliBinary(@Nullable String agentCliBinary) {
        return agentCliBinary == null ? DEFAULT_AGENT_CLI_BINARY : agentCliBinary;
    }

    /**
     * Resolves the unset case to {@code fallback} and rejects a non-positive value for any of the
     * three subprocess deadlines (FR5, design D8 of bound-subprocess-commands). A deadline of zero
     * or less would kill every command before it could start, so it is a configuration mistake
     * caught at startup rather than a per-command mystery; a malformed value ({@code "banana"})
     * never reaches here, since Spring's Duration conversion fails the bind one layer up. One
     * shared validator over three copies: the three differ only in default and property name, and
     * {@code propertyName} keeps the startup error pointing at the knob the operator set.
     */
    static Duration positiveTimeout(@Nullable Duration configured, Duration fallback, String propertyName) {
        if (configured == null) {
            return fallback;
        }
        if (configured.isZero() || configured.isNegative()) {
            throw new IllegalArgumentException(propertyName + " must be positive");
        }
        return configured;
    }

    /** Resolves the unset case to {@link FactoryProperties.Tracker}'s own defaults (design D5, D10). */
    static FactoryProperties.Tracker tracker(FactoryProperties.@Nullable Tracker tracker) {
        return tracker == null ? new FactoryProperties.Tracker(null, null) : tracker;
    }

    /**
     * Resolves the unset case to an empty map (no check provider configured, no connection profile
     * defined) and defends the map's immutability. No key or value is interpreted here: both {@code
     * factory.check} and {@code factory.connections} are open-ended sets of named subsections whose
     * content only the built-in's own subsection validator may grade (FR4, FR5, FR16, design D12 of
     * add-plugin-architecture) — which is why the vendor-shaped {@code Check.Github}
     * record with its both-or-neither constructor is gone from core. The one reshaping done here is
     * structural, not interpretive: a list the Binder turned into an index-keyed map is a list again
     * ({@link IndexedLists}, finding F130 of tighten-spec-contract), so every raw subsection reaches
     * its provider in the shape the operator wrote.
     */
    static Map<String, Map<String, Object>> subsections(@Nullable Map<String, Map<String, Object>> sections) {
        if (sections == null) {
            return Map.of();
        }
        var copy = new LinkedHashMap<String, Map<String, Object>>();
        sections.forEach((name, content) ->
                copy.put(name, content == null ? Map.of() : Map.copyOf(IndexedLists.inSubsection(content))));
        return Map.copyOf(copy);
    }

    /**
     * Resolves the unset case to an empty map (every executor under the default account) and defends
     * the map's immutability. Nothing is graded here: whether a key names an executor is a question
     * of the startup law, and the value's grammar is graded beside it by {@code ProviderAccounts}, so
     * every problem is one located error of one pass (FR12 of add-subscription-limit-gate). A key the
     * operator wrote with no value binds as an absent value; it is kept as an empty one, so the
     * grading names it rather than the binder failing on it.
     */
    static Map<String, String> providerAccounts(@Nullable Map<String, @Nullable String> accounts) {
        if (accounts == null) {
            return Map.of();
        }
        var copy = new LinkedHashMap<String, String>();
        accounts.forEach((executor, account) -> copy.put(executor, account == null ? "" : account));
        return Map.copyOf(copy);
    }
}
