package com.github.oinsio.gnomish.e2e.paidsmoke

import com.github.oinsio.gnomish.adapter.agent.claude.ClaudeEnvironment
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.testfixtures.TestChildEnvironment
import groovy.transform.CompileStatic

/**
 * The credentials a paid smoke spec hands the real CLI when its rounds run through the factory's
 * repo-policy isolation (NFR-S2, design D4 of harden-verification-integrity): every agent round
 * gets a fresh configuration directory the factory makes, so a login the operator made under
 * {@code HOME} (on macOS, in the keychain) does not reach it, and a round authenticates only through
 * the describe's credential variables ({@link ClaudeEnvironment#CREDENTIALS}). A spec of that kind
 * takes its credentials here: {@link #required} as its precondition and as the {@code extraEnv} of
 * the {@code gnomish run} it spawns, and {@link #allowlist} for a launch of the CLI it makes itself
 * beside the run, so both authenticate by the same variables.
 *
 * <p>A spec that launches the CLI outside the factory's isolation, with no configuration-directory
 * variable, may still rely on the operator's login and checks it with {@link ClaudeLoginPreflight}.
 *
 * <p>Statically compiled for the reason {@link PaidSmokeAgentLauncher} states.
 *
 * <p>Implements FR5, NFR-S2 of harden-verification-integrity.
 */
@CompileStatic
final class PaidSmokeCredentials {

    private PaidSmokeCredentials() {}

    /**
     * The describe's credential variables {@code environment} holds, blank as absent, in {@link
     * ClaudeEnvironment#CREDENTIALS} order.
     *
     * @param environment the environment to read; the test JVM's own by default
     */
    static Map<String, String> variables(Map<String, String> environment = System.getenv()) {
        Map<String, String> present = [:]
        ClaudeEnvironment.CREDENTIALS.each { String name ->
            String value = environment[name]
            if (value != null && !value.isBlank()) {
                present[name] = value
            }
        }
        present
    }

    /**
     * {@link #variables}, failing fast when none of them carries a secret.
     *
     * @param environment the environment to read; the test JVM's own by default
     * @throws IllegalStateException naming {@link ClaudeEnvironment#SECRETS} when none is set
     */
    static Map<String, String> required(Map<String, String> environment = System.getenv()) {
        Map<String, String> present = variables(environment)
        if (!ClaudeEnvironment.SECRETS.any { String name ->
                    present.containsKey(name)
                }) {
            throw new IllegalStateException('paidSmokeTest: a factory round receives credentials only through '
            + "the describe's variables, never the operator's login; export one of ${ClaudeEnvironment.SECRETS} "
            + 'and retry')
        }
        present
    }

    /**
     * The allowlist a launch of the CLI beside a factory run takes: the host base set and the
     * describe's credential variables, values from the test JVM's environment.
     */
    static ChildEnvAllowlist allowlist() {
        TestChildEnvironment.hostAllowlist(ClaudeEnvironment.CREDENTIALS, [])
    }
}
