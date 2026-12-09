package com.github.oinsio.gnomish.domain.engine.port;

import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck;

/**
 * A round about to start an executor, as the engine hands it to {@link RoundGate#admit} (design D18
 * of add-subscription-limit-gate): its kind — the variant — the executor it runs, by the registry
 * name the engine's one naming gives it ({@code DescribedExecutors.executorOf}), and the block its
 * request is built from. The three kinds build their requests' settings differently, so the round's
 * configured model is resolved from the kind and the block by the one owner of that model ({@code
 * RoundModel}), never by the engine.
 *
 * <p>Inert value data.
 *
 * <p>Implements FR8 of add-subscription-limit-gate.
 */
public sealed interface GatedRound {

    /** The registry name of the executor the round starts; never blank. */
    String executor();

    /**
     * A stage round.
     *
     * @param executor the registry name of the stage's executor; never blank
     * @param block the stage's executor block; never null
     */
    record Stage(String executor, StageDefinition.Executor block) implements GatedRound {}

    /**
     * An executor check of a stage's verify chain — a {@code judge} as its check round reads it.
     *
     * @param executor the registry name of the executor the check names; never blank
     * @param check the check; never null
     */
    record Check(String executor, VerifyCheck.Executor check) implements GatedRound {}

    /**
     * The consult of a stage's arbiter.
     *
     * @param executor the registry name of the arbiter's executor; never blank
     * @param block the {@code decisions} section's executor block; never null
     */
    record Consult(String executor, StageDefinition.Executor block) implements GatedRound {}
}
