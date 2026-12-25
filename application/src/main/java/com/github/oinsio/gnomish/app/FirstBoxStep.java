package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.run.SandboxRunSupport;
import com.github.oinsio.gnomish.sandbox.EnvironmentLaw;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The first box of a fresh container task, made live before the engine runs (design D22 of
 * add-sandbox-base-image), through the port's one first-box step ({@link
 * SandboxRunSupport#firstBox}). Without it a run whose law declares no program executor gets its
 * first box from the first round, inside the engine's catch-all, so an operator precondition refusal
 * would park the task as cannot-execute instead of ending the run with the precondition's typed
 * result.
 *
 * <p>Both fresh paths take it once the task branch exists (the seed clone reads it) — {@link
 * TakeContainerFreshClaim} for {@code take}, {@link ContainerTerminalDrive#runFresh} for {@code run}
 * (after its runner-start sweep). Whoever asks for the box next gets the recorded one, so nothing is
 * materialized twice. That is the describe preflight, before the engine, when the law declares a
 * program executor ({@link DescribeMedium.Box}), and then the first round, which opens on the same tip.
 *
 * <p>A failure {@link OperatorPreconditionRefusals} names leaves the path. Any other is left to that
 * next asker, which meets it again: out of the preflight it is thrown before the engine runs, and the
 * first round escalates it as cannot-execute, the class it had before this step existed.
 *
 * <p>Implements FR14, NFR-R2 of add-sandbox-base-image.
 */
final class FirstBoxStep {

    private static final Logger log = LoggerFactory.getLogger(FirstBoxStep.class);

    private FirstBoxStep() {}

    /**
     * Makes the box of {@code firstStage} live.
     *
     * @param support the run's sandbox support, bound to the created task branch; never null
     * @param firstStage the stage the engine runs first; never blank
     * @param law the run's opened law, sealed into the box (design D8 as amended 2026-12-04 of
     *     harden-verification-integrity); never null
     * @throws RuntimeException the failure itself when it is an operator precondition refusal
     */
    static void makeLive(SandboxRunSupport support, String firstStage, EnvironmentLaw law) {
        try {
            support.firstBox(law);
        } catch (RuntimeException failure) {
            if (OperatorPreconditionRefusals.kindOf(failure).isPresent()) {
                throw failure;
            }
            // One failure, one log (logging.md): the describe preflight or the first round meets the
            // failure again, and what becomes of it there is the line the operator gets.
            log.debug("first box for stage {} not made live early; the first round meets it", firstStage, failure);
        }
    }
}
