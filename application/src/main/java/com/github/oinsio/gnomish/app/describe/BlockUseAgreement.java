package com.github.oinsio.gnomish.app.describe;

import com.github.oinsio.gnomish.domain.pipeline.ConfigError;
import com.github.oinsio.gnomish.domain.pipeline.DecisionsSection;
import com.github.oinsio.gnomish.domain.pipeline.ExecutorDeclaration;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck;
import com.github.oinsio.gnomish.executorcontract.Describe;
import com.github.oinsio.gnomish.executorcontract.Role;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The describe agreement of the executor blocks a stage declares beside its own (design D12 of
 * extract-agent-round-runner; FR1 of add-decision-arbiter): each {@code judge} check's block and the
 * {@code decisions:} section's block. A block naming a described executor needs it to serve the
 * role its use site implies — {@code verdict} for a judge, {@code decision} for the section — the
 * error located at the block's {@code <where>.name} and naming the stage, the use site, the
 * executor and the role; and, in the protocol this factory speaks, the block's settings must
 * satisfy that executor's schema as a stage's block naming it does ({@link
 * SettingsAgreement#blockErrors}). A block naming no described executor — an {@code agent-cli}
 * block, or one whose program could not answer — is not judged here. Called by {@link
 * DescribeAgreement}, which owns the error order. Pure.
 *
 * <p>Implements FR13, UX1 of extract-agent-round-runner; FR1 of add-decision-arbiter.
 */
final class BlockUseAgreement {

    private BlockUseAgreement() {}

    /**
     * The disagreements of {@code stage}'s judge blocks, in check order, then of its decisions block.
     *
     * @param definition the law; never null
     * @param stage the stage declaring the blocks; never null
     * @param answers the describe answer per described executor name; never null
     * @return every located disagreement; possibly empty
     */
    static List<ConfigError> errors(
            PipelineDefinition definition, StageDefinition stage, Map<String, Describe> answers) {
        List<ConfigError> errors = new ArrayList<>();
        List<VerifyCheck> checks = stage.verify();
        for (int index = 0; index < checks.size(); index++) {
            if (checks.get(index) instanceof VerifyCheck.Judge judge) {
                String useSite = "judge check '%s' of stage '%s'".formatted(judge.criteriaFile(), stage.name());
                Use use = new Use("verify[%d].executor".formatted(index), judge.executor(), useSite, Role.VERDICT);
                judge(definition, stage, answers, use, errors);
            }
        }
        DecisionsSection decisions = stage.decisions();
        if (decisions != null) {
            String useSite = "the decisions section of stage '%s'".formatted(stage.name());
            judge(
                    definition,
                    stage,
                    answers,
                    new Use(DecisionsSection.EXECUTOR, decisions.executor(), useSite, Role.DECISION),
                    errors);
        }
        return errors;
    }

    /**
     * One block's use: where it is declared, the block, the use site's phrase and the role it needs.
     */
    private record Use(String where, StageDefinition.Executor block, String useSite, Role needed) {}

    private static void judge(
            PipelineDefinition definition,
            StageDefinition stage,
            Map<String, Describe> answers,
            Use use,
            List<ConfigError> errors) {
        String name = use.block().name();
        Describe describe = name == null ? null : answers.get(name);
        if (name == null || describe == null) {
            return;
        }
        String manifest = "stages/%s/stage.yaml".formatted(stage.name());
        if (!describe.roles().contains(use.needed())) {
            errors.add(new ConfigError(
                    manifest,
                    use.where() + ".name",
                    DescribeAgreement.unserved(name, use.useSite(), use.needed(), describe)));
        }
        if (describe.protocolVersion() == Describe.SPOKEN_PROTOCOL_VERSION) {
            for (ExecutorDeclaration declaration : definition.executors()) {
                if (declaration.name().equals(name)) {
                    errors.addAll(
                            SettingsAgreement.blockErrors(stage, use.where(), use.block(), declaration, describe));
                }
            }
        }
    }
}
