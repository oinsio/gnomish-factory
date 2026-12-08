package com.github.oinsio.gnomish.adapter.agent.runner;

import com.github.oinsio.gnomish.adapter.agent.program.ProgramFailures;
import com.github.oinsio.gnomish.executorcontract.Describe;
import com.github.oinsio.gnomish.executorcontract.ExecutorResult;
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason;
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The repo-local policy isolation a dialect's describe declares, as the runner applies it to one
 * round (design D4 of harden-verification-integrity): the configuration-directory variable, set to a
 * factory-owned directory made for the round, and the repo-policy-disabling flags, appended to the
 * dialect's argv. The runner is the one place a describe-declared flag reaches an argv and the
 * variable reaches a child, for every dialect; a flag the dialect's own rendering already carries on
 * every round is not declared in its describe, so no flag has two owners (D8, the repo-policy row).
 *
 * <p>The directory is a fresh path under the round environment's scratch area, written before the
 * CLI starts with {@link #SETTINGS_FILE} holding {@link #SETTINGS} and nothing else: no file from the
 * operator's home, no credential file. The CLI may write its own state there during the round; the
 * path is never handed to a later round, and it leaves with the environment's scratch area — the host
 * round's environment at the round's close or discard, the box with its attempt (D11). A round's
 * credentials reach it only as the describe's credential variables (NFR-S2).
 *
 * <p>A describe that declares neither a variable nor a flag has no isolation to apply; the runner
 * refuses such a round rather than run it against the working copy's policy files ({@link
 * #declaresNone}).
 *
 * <p>A class rather than a record: PIT cannot mutate a record's methods reliably (the JVMTI
 * redefinition limit, {@code testing.md}), and these methods hold the decisions.
 *
 * <p>Implements FR5, NFR-S2, M2 of harden-verification-integrity.
 */
final class IsolationArgv {

    /** The one file the factory writes into a round's configuration directory. */
    static final String SETTINGS_FILE = "settings.json";

    /** Its content: no settings, so nothing widens the policy the argv compiles. */
    static final String SETTINGS = "{}\n";

    private final @Nullable String configDirVariable;
    private final List<String> flags;

    /**
     * @param configDirVariable the variable naming the CLI's configuration directory, or null when the
     *     describe declares none
     * @param flags the repo-policy-disabling flags, in declared order; never null
     */
    private IsolationArgv(@Nullable String configDirVariable, List<String> flags) {
        this.configDirVariable = configDirVariable;
        this.flags = List.copyOf(flags);
    }

    /**
     * The isolation {@code describe} declares.
     *
     * @param describe the dialect's describe; never null
     * @return its isolation; never null
     */
    static IsolationArgv of(Describe describe) {
        return new IsolationArgv(describe.configDirVariable(), describe.policyDisablingFlags());
    }

    /** True when the describe declares neither a configuration-directory variable nor a flag. */
    boolean declaresNone() {
        return configDirVariable == null && flags.isEmpty();
    }

    /**
     * The result of a round whose describe declares no isolation ({@link #declaresNone}): {@code
     * failed/infrastructure} naming the executor, before anything is started or written.
     *
     * @param name the executor's name; never blank
     * @return the refusal; never null
     */
    static ExecutorResult refusal(String name) {
        return ProgramFailures.infrastructure(
                ProgramFailures.Subject.AGENT,
                name,
                InfrastructureReason.REFUSED,
                "its describe declares no repo-policy isolation: neither a configuration-directory variable nor a"
                        + " policy-disabling flag",
                UntrustedText.factory(""));
    }

    /**
     * {@code argv} with the declared flags appended, each once, in declared order.
     *
     * @param argv the dialect's rendered argv, binary first; never null
     * @return the round's argv; immutable
     */
    List<String> appendedTo(List<String> argv) {
        List<String> round = new ArrayList<>(argv);
        round.addAll(flags);
        return List.copyOf(round);
    }

    /**
     * Makes the round's configuration directory in {@code environment}'s scratch area and names it in
     * the declared variable; nothing when no variable is declared.
     *
     * @param environment the round's environment; materialized; never null
     * @param name the executor's name, which the directory is named after; never blank
     * @return the variable and the directory, or empty; never null
     */
    Map<String, String> variables(TaskExecutionEnvironment environment, String name) {
        if (configDirVariable == null) {
            return Map.of();
        }
        String directory = environment.scratchRoot() + "/config-" + name + "-" + UUID.randomUUID();
        environment.putFile(directory + "/" + SETTINGS_FILE, SETTINGS.getBytes(StandardCharsets.UTF_8));
        return Map.of(configDirVariable, directory);
    }
}
