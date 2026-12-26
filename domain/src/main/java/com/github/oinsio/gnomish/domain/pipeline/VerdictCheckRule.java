package com.github.oinsio.gnomish.domain.pipeline;

import java.util.ArrayList;
import java.util.List;

/**
 * The pure rules over what a verify check asks of its verdict executor that the law alone decides
 * (design D3, D6 of migrate-verify-to-executor-contract):
 *
 * <ol>
 *   <li>an {@code scm-status} check declares a non-empty {@code expected} list — the context names
 *       it waits for, the only cure for "pending forever" (FR4);
 *   <li>an {@code external} or {@code executor:} check names an executor of the registry: one of the
 *       seven built-ins a check may name ({@link BuiltInExecutors#CHECK_NAMES}) or a law declaration. An
 *       unknown name is reported listing exactly that union, so the built-ins' names are offered
 *       whether or not the law names them (design D18, "The six built-in names have one owner"; FR1,
 *       UX2). The reserved {@code claude} entry is not among them: an agent reaches a check only
 *       through a {@code judge} check's executor block, so a check naming it is an unknown executor,
 *       as it was before the name was reserved (design D12 of extract-agent-round-runner).
 * </ol>
 *
 * <p>Where a check runs is not judged here: no check declares it any more (FR10, design D11 of
 * harden-verification-integrity) — a command check runs in the attempt's verification box and a
 * {@code program} or {@code judge} request in a box of its own, so a credentialed executor's token
 * never reaches the round box whatever the manifest says.
 *
 * <p>Whether the named executor serves role {@code verdict} is not judged here: a program's roles
 * are its describe's, which exists only once the task's execution environment is live, so the
 * describe preflight judges it ({@code DescribeAgreement}, the check use site).
 *
 * <p>Problems are located {@link ConfigError}s naming the stage manifest and the check's field;
 * nothing is thrown. Order: the main-line stages in pipeline order, then the side stages
 * ({@link PipelineStages#all}), checks in check order.
 *
 * <p>Implements FR1, FR4, UX2 of migrate-verify-to-executor-contract; FR14 of
 * extract-agent-round-runner; FR10 of harden-verification-integrity; FR2 of add-signal-transitions.
 */
public final class VerdictCheckRule {

    private VerdictCheckRule() {}

    /**
     * Validates every verify check of every stage.
     *
     * @param model the typed pipeline model
     * @return every located problem; immutable, possibly empty
     */
    public static List<ConfigError> validate(PipelineDefinition model) {
        List<String> registry = new ArrayList<>(BuiltInExecutors.CHECK_NAMES);
        for (ExecutorDeclaration declaration : model.executors()) {
            registry.add(declaration.name());
        }
        List<ConfigError> errors = new ArrayList<>();
        for (StageDefinition stage : PipelineStages.all(model)) {
            String manifest = "stages/%s/stage.yaml".formatted(stage.name());
            List<VerifyCheck> checks = stage.verify();
            for (int index = 0; index < checks.size(); index++) {
                if (checks.get(index) instanceof VerifyCheck.Executor check) {
                    validateExpected(manifest, index, check, errors);
                    validateName(manifest, index, check, registry, errors);
                }
            }
        }
        return List.copyOf(errors);
    }

    private static void validateExpected(
            String manifest, int index, VerifyCheck.Executor check, List<ConfigError> errors) {
        if (check.executorName().equals(VerifyCheck.Executor.SCM_STATUS)
                && check.expected().isEmpty()) {
            errors.add(new ConfigError(
                    manifest,
                    "verify[%d].expected".formatted(index),
                    ("scm-status check '%s' declares no expected contexts;"
                                    + " list the context names it waits for under 'expected'")
                            .formatted(check.checkId())));
        }
    }

    private static void validateName(
            String manifest, int index, VerifyCheck.Executor check, List<String> registry, List<ConfigError> errors) {
        String name = check.executorName();
        if (name.isBlank() || registry.contains(name)) {
            return;
        }
        String field = check.token() == VerifyCheck.Token.EXTERNAL ? "provider" : "executor";
        errors.add(new ConfigError(
                manifest,
                "verify[%d].%s".formatted(index, field),
                "check '%s' names unknown executor '%s'; the registry's executors are %s"
                        .formatted(check.checkId(), name, String.join(", ", registry))));
    }
}
