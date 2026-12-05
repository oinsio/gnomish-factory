package com.github.oinsio.gnomish.serveobservability.json;

import org.jspecify.annotations.Nullable;

/**
 * The JSON contract's {@code roundOutcome} ledger line (NFR-O2, UX3 of define-executor-contract):
 * one per executor round, naming the executor, the role and the status in the words of {@code
 * executor=<name>@<version> role=<role> status=<status>[/<class>]}.
 *
 * @param version the contract version; always {@code 1}
 * @param type the line-type discriminator; always {@code "roundOutcome"}
 * @param instance the writing process's identity
 * @param at ISO-8601 UTC instant the round finished
 * @param taskId the tracker's task id
 * @param stage the stage the round ran
 * @param attempt the round's 0-based number in the stage
 * @param executor {@code <name>@<version>}, or {@code <name>} for an executor with no describe
 * @param role the round's role token
 * @param status {@code <status>[/<class>]}
 * @param check the check's index in the stage's {@code verify} list; null for a stage round
 *     (migrate-verify-to-executor-contract, NFR-O1)
 * @param resumedKey the prefix of the key a resumed check's wait was taken up with; null otherwise
 *     (migrate-verify-to-executor-contract, UX3); for a stage round, the key it was resumed with
 *     (extract-agent-round-runner, UX3)
 * @param pendingKey the prefix of the key a stage round went pending with on the writing instance;
 *     null otherwise (extract-agent-round-runner, UX3)
 * @param severity a check's severity token, {@code blocking} or {@code advisory}; null for a stage
 *     round (harden-verification-integrity, FR6)
 */
public record RoundOutcomeLineDto(
        int version,
        String type,
        InstanceDto instance,
        String at,
        String taskId,
        String stage,
        int attempt,
        String executor,
        String role,
        String status,
        @Nullable Integer check,
        @Nullable String resumedKey,
        @Nullable String pendingKey,
        @Nullable String severity) {}
