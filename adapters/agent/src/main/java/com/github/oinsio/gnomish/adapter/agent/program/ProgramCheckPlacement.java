package com.github.oinsio.gnomish.adapter.agent.program;

import com.github.oinsio.gnomish.domain.pipeline.ConfigError;
import com.github.oinsio.gnomish.domain.pipeline.ExecutorDeclaration;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.domain.pipeline.PipelineStages;
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Where a {@code program} verdict check can be bound in this change (design D18 of
 * migrate-verify-to-executor-contract, "A {@code program} check outside a fresh box"; proposal NG14):
 * only through the fresh box of {@link ProgramCheckBinding}, so only in container mode, where every
 * request of a check gets a box of its own (design D11 of harden-verification-integrity: no check
 * declares its box any more). This is the owner that knows which placements bind; a check naming one
 * of the law's programs in host mode is a located {@link ConfigError} naming the check (its manifest
 * and {@code verify[<i>]}) and the executor, which run assembly joins to the describe refusal's
 * errors. A {@code judge} check whose block is a {@code program} is placed as its check round is
 * ({@link VerifyCheck.Judge#asExecutorCheck()}), so it is refused in host mode alike (design D2 of
 * extract-agent-round-runner). Pure.
 *
 * <p>The first change that binds a {@code program} check outside the fresh box (NG14's pickup) lifts
 * the refusal for its medium.
 *
 * <p>Implements FR1, FR3 of migrate-verify-to-executor-contract; FR4 of extract-agent-round-runner;
 * FR10 of harden-verification-integrity.
 */
public final class ProgramCheckPlacement {

    private static final String HOST_RUN = "a host-mode run has no fresh box; run the stage in container mode";

    private ProgramCheckPlacement() {}

    /**
     * The checks of {@code definition} naming a program that this run could not bind.
     *
     * @param definition the run's law; never null
     * @param freshBoxes whether the run has fresh boxes: container mode
     * @return one located error per such check, in pipeline order; empty when every one binds
     */
    public static List<ConfigError> refusals(PipelineDefinition definition, boolean freshBoxes) {
        if (freshBoxes) {
            return List.of();
        }
        Set<String> programs =
                definition.executors().stream().map(ExecutorDeclaration::name).collect(Collectors.toSet());
        List<ConfigError> errors = new ArrayList<>();
        for (StageDefinition stage : PipelineStages.all(definition)) {
            List<VerifyCheck> checks = stage.verify();
            for (int index = 0; index < checks.size(); index++) {
                var check = asCheckRound(checks.get(index));
                if (programs.contains(check.executorName())) {
                    errors.add(new ConfigError(
                            "stages/%s/stage.yaml".formatted(stage.name()),
                            "verify[%d]".formatted(index),
                            "check '%s' names program executor '%s', which runs only in a fresh box: %s"
                                    .formatted(check.checkId(), check.executorName(), HOST_RUN)));
                }
            }
        }
        return errors;
    }

    /** The check as its check round names it: a judge by the executor its block resolves to. */
    private static VerifyCheck.Executor asCheckRound(VerifyCheck check) {
        return switch (check) {
            case VerifyCheck.Executor executor -> executor;
            case VerifyCheck.Judge judge -> judge.asExecutorCheck();
        };
    }
}
