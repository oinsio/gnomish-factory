package com.github.oinsio.gnomish.domain.pipeline;

import java.util.List;
import java.util.Map;

/**
 * The one owner of a round's configured model (design D18 of add-subscription-limit-gate; the
 * single-owner row "The configured model of a round"): the model its executor is sent, which is the
 * {@link ExecutorSettings#MODEL_KEY} key of the settings the round's request carries — blank when
 * none is configured. Two sides, one rule:
 *
 * <ul>
 *   <li><b>Normalising</b> ({@link #of(Map)}): the key of a settings map as a {@code String}, blank
 *       when it is absent or holds no string. A dialect sees the request's settings and nothing else,
 *       so this is the only form it can read the launch's model by.
 *   <li><b>By kind</b> ({@link #ofStage}, {@link #ofCheck}, {@link #ofConsult}): the settings a
 *       round's request is built with, named through the same {@link ExecutorSettings} factory that
 *       kind's request uses, then normalised. A stage round of a {@code program} block layers its
 *       declaration under the block ({@link ExecutorSettings#of(ExecutorDeclaration,
 *       StageDefinition.Executor)}); every other stage block, a consult and a {@code judge} check send
 *       the block's check half ({@link ExecutorSettings#ofCheckHalf}); an executor check sends its own
 *       settings, the judge's check half already among them ({@link VerifyCheck.Judge#asExecutorCheck}).
 * </ul>
 *
 * <p>So the model a round is judged by — the provider conditions' gate and closer — is the model its
 * executor was sent, by construction: {@code RoundModelOwnerSpec} keeps every read of the key from a
 * settings map inside this class. A blank model is covered by an all-model condition only, by {@code
 * ModelScope.covers}' own rule.
 *
 * <p>Pure and stateless.
 *
 * <p>Implements FR8, FR10 of add-subscription-limit-gate.
 */
public final class RoundModel {

    private RoundModel() {}

    /**
     * The configured model in {@code settings}.
     *
     * @param settings a request's settings, as plain JDK values; never null
     * @return the {@code model} key's value when it is a string, otherwise blank; never null
     */
    public static String of(Map<String, ?> settings) {
        return settings.get(ExecutorSettings.MODEL_KEY) instanceof String model ? model : "";
    }

    /**
     * The configured model of a stage round of {@code block}.
     *
     * @param block the stage's executor block; never null
     * @param declarations the law's executor declarations, the one a {@code program} block names
     *     among them; never null
     * @return the model the stage's executor is sent, blank when none; never null
     */
    public static String ofStage(StageDefinition.Executor block, List<ExecutorDeclaration> declarations) {
        if (block.type() == ExecutorType.PROGRAM) {
            for (ExecutorDeclaration declaration : declarations) {
                if (declaration.name().equals(block.name())) {
                    return of(ExecutorSettings.of(declaration, block).values());
                }
            }
        }
        return of(ExecutorSettings.ofCheckHalf(block));
    }

    /**
     * The configured model of an executor check — a {@code judge} as its check round reads it.
     *
     * @param check the check; never null
     * @return the model the check's executor is sent, blank when none; never null
     */
    public static String ofCheck(VerifyCheck.Executor check) {
        return of(check.settings());
    }

    /**
     * The configured model of a consult of the arbiter {@code block} names.
     *
     * @param block the {@code decisions} section's executor block; never null
     * @return the model the arbiter's executor is sent, blank when none; never null
     */
    public static String ofConsult(StageDefinition.Executor block) {
        return of(ExecutorSettings.ofCheckHalf(block));
    }
}
