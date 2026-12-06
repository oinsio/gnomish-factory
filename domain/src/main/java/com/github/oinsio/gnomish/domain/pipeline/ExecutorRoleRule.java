package com.github.oinsio.gnomish.domain.pipeline;

import com.github.oinsio.gnomish.domain.engine.ExecutorRole;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * The catalog-free half of the role rule over an executor block declared beside a stage's own
 * (design D12 of extract-agent-round-runner; design D2 of add-decision-arbiter): the executor the
 * block resolves to must serve the role its use site needs — a {@code judge} check's block role
 * {@code verdict}, a {@code decisions:} section's block role {@code decision} ({@link UseSite}). Two
 * block types are judged here because what they resolve to is fixed by the factory, not by the law:
 *
 * <ul>
 *   <li>{@code command} resolves to the {@link BuiltInExecutors#COMMAND} built-in, refused unless its
 *       roles, {@link BuiltInExecutors#COMMAND_ROLES} — the one statement its describe also maps —
 *       hold the needed role;</li>
 *   <li>{@code api} resolves to no executor at all ({@link ApiExecutorRule}).</li>
 * </ul>
 *
 * <p>The other two are judged where their describe is known: {@code agent-cli} resolves to {@link
 * BuiltInExecutors#CLAUDE}, whose describe — the Claude dialect's — lists {@code verdict} and {@code
 * decision}; a {@code program} block resolves to the law's declaration it names, whose describe
 * answer the describe preflight holds against the needed role ({@code DescribeAgreement} in {@code
 * :application}).
 *
 * <p>An error is located at the block's {@code <where>.type} of the stage manifest and names the
 * executor and the role; nothing is thrown. Called by {@link StageSanityRule} for a judge and by
 * {@link DecisionsSectionRule} for a decisions section, each after the block's {@link
 * StageMechanismRule}.
 *
 * <p>Implements FR13, UX1 of extract-agent-round-runner; FR1 of add-decision-arbiter.
 */
final class ExecutorRoleRule {

    /** Where a block beside the stage's own is declared, and the role it needs there. */
    enum UseSite {
        /** A {@code judge} check's block: it grades, so it serves {@code verdict}. */
        JUDGE(ExecutorRole.VERDICT, "a judge check"),
        /** A {@code decisions:} section's block: it chooses, so it serves {@code decision}. */
        DECISIONS(ExecutorRole.DECISION, "a decisions section");

        private final ExecutorRole role;
        private final String phrase;

        UseSite(ExecutorRole role, String phrase) {
            this.role = role;
            this.phrase = phrase;
        }
    }

    private ExecutorRoleRule() {}

    static void validate(
            String manifest, String where, StageDefinition.Executor executor, UseSite site, List<ConfigError> errors) {
        String reason =
                switch (executor.type()) {
                    case COMMAND -> commandReason(BuiltInExecutors.COMMAND_ROLES, site.role);
                    case API -> "executor type 'api' resolves to no executor";
                    case AGENT_CLI, PROGRAM -> null;
                };
        if (reason != null) {
            String role = wire(site.role);
            errors.add(new ConfigError(
                    manifest,
                    where + ".type",
                    reason
                            + "; %s needs an executor that serves role %s (type agent-cli, or a program whose describe lists %s)"
                                    .formatted(site.phrase, role, role)));
        }
    }

    /**
     * Why a {@code command} block is refused, decided by the built-in's roles.
     *
     * @param roles the roles the {@code command} built-in serves ({@link BuiltInExecutors#COMMAND_ROLES})
     * @param needed the role the block's use site needs
     * @return the refusal naming the roles it serves, or {@code null} when they hold {@code needed}
     */
    static @Nullable String commandReason(List<ExecutorRole> roles, ExecutorRole needed) {
        if (roles.contains(needed)) {
            return null;
        }
        String served = roles.stream().map(ExecutorRoleRule::wire).collect(Collectors.joining(", "));
        return "executor type 'command' resolves to the built-in executor '%s', which serves only role %s"
                .formatted(BuiltInExecutors.COMMAND, served);
    }

    private static String wire(ExecutorRole role) {
        return "'" + role.name().toLowerCase(Locale.ROOT) + "'";
    }
}
