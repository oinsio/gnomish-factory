package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.tracker.ConditionKey;
import com.github.oinsio.gnomish.domain.pipeline.BuiltInExecutors;
import com.github.oinsio.gnomish.domain.pipeline.ConfigError;
import com.github.oinsio.gnomish.domain.pipeline.ExecutorDeclaration;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The account each executor of this factory runs under at its model provider (FR12, design D5 of
 * add-subscription-limit-gate): the value of {@code factory.provider-accounts.<executor name>} when
 * the operator set it, and {@link #DEFAULT_ACCOUNT} otherwise. No executor can name its account
 * before a claim (proposal NG8), so this setting is how two factories on different accounts tell
 * each other apart; nothing here reads a credential, and nothing derived from one can reach a key.
 *
 * <p>The one owner of the account resolution: the default is spelled here and nowhere else, and a
 * consumer that needs the condition key of an executor — the in-force rule, the recorder, the closer,
 * the run line — takes it from {@link #keyOf}, never builds the pair itself.
 *
 * <p><b>Grading.</b> The setting is graded once at startup against the startup law ({@link #graded}):
 * a key that names no executor the factory knows — a built-in ({@link BuiltInExecutors#NAMES}) or
 * one the law declares — and a value outside the condition token grammar ({@link
 * ConditionKey#isToken}), which every adapter writes and reads back, are located configuration
 * errors, every one listed in key order. An account the factory accepts is therefore never refused
 * later by a tracker's write.
 *
 * <p>Built only by {@link #graded} and immutable ({@code process-invariants.md}).
 *
 * <p>Implements FR12 of add-subscription-limit-gate.
 */
public final class ProviderAccounts {

    /** The account of an executor the operator's setting does not name. */
    public static final String DEFAULT_ACCOUNT = "default";

    /** The file a located account error is reported against: the operator's configuration. */
    static final String OPERATOR_CONFIGURATION = "operator configuration";

    /** The setting's prefix; a key below it is an executor name. */
    static final String PREFIX = "factory.provider-accounts.";

    private final Map<String, String> named;

    private ProviderAccounts(Map<String, String> named) {
        this.named = Map.copyOf(named);
    }

    /**
     * The factory's accounts, graded against the law the factory started on.
     *
     * @param configured the operator's {@code factory.provider-accounts} map, keyed by executor name;
     *     never null
     * @param definition the startup law, whose declarations name the executors beside the built-ins;
     *     never null
     * @return the graded accounts; never null
     * @throws PipelineLoadFailedException naming every located problem, when there is one
     */
    static ProviderAccounts graded(Map<String, String> configured, PipelineDefinition definition) {
        List<ConfigError> errors = problems(configured, definition);
        if (!errors.isEmpty()) {
            throw new PipelineLoadFailedException(PipelineStartup.render(errors));
        }
        return new ProviderAccounts(configured);
    }

    /**
     * The accounts of a setting this command grades before any round can meet a hold, read without
     * the law: the run's exception reporting is built at the composition root, before {@code run}
     * loads its law, and renders a hold's line only after {@link PipelineStartup#load} graded the same
     * {@code factory.provider-accounts} map (UX4 of add-subscription-limit-gate). A setting that fails
     * the grading ends the run before a round, so no line is ever rendered from an ungraded value.
     *
     * @param configured the operator's {@code factory.provider-accounts} map; never null
     * @return the accounts; never null
     */
    static ProviderAccounts gradedAtLoad(Map<String, String> configured) {
        return new ProviderAccounts(configured);
    }

    /**
     * The condition key of {@code executor}: its name and the account it runs under.
     *
     * @param executor the registry name of the executor; never null
     * @return the key; never null
     */
    public ConditionKey keyOf(String executor) {
        return new ConditionKey(executor, named.getOrDefault(executor, DEFAULT_ACCOUNT));
    }

    private static List<ConfigError> problems(Map<String, String> configured, PipelineDefinition definition) {
        Set<String> known = new TreeSet<>(BuiltInExecutors.NAMES);
        definition.executors().stream().map(ExecutorDeclaration::name).forEach(known::add);
        List<ConfigError> errors = new ArrayList<>();
        new TreeMap<>(configured).forEach((executor, account) -> {
            String where = PREFIX + executor;
            if (!known.contains(executor)) {
                errors.add(new ConfigError(
                        OPERATOR_CONFIGURATION,
                        where,
                        "no executor named '%s' runs in this factory; the executors it knows: %s"
                                .formatted(executor, known)));
            }
            // The value is not quoted: an operator who pasted a secret here must not see it printed.
            if (!ConditionKey.isToken(account)) {
                errors.add(new ConfigError(
                        OPERATOR_CONFIGURATION,
                        where,
                        "the value is not an account name: a letter or digit, then up to 127 letters,"
                                + " digits or . _ @ + - (" + ConditionKey.tokenGrammar() + ")"));
            }
        });
        return errors;
    }
}
