package com.github.oinsio.gnomish.domain.engine.port;

import com.github.oinsio.gnomish.domain.engine.ConsultOutcome;
import com.github.oinsio.gnomish.domain.engine.ExecutionResult;

/**
 * The final result of a round a {@link RoundGate} admitted, as the engine tells it (design D18 of
 * add-subscription-limit-gate): the engine's result of a stage round or an executor check, or the
 * mapped outcome of a consult. Which of them proves the provider answers is the port's question.
 *
 * <p>Inert value data.
 *
 * <p>Implements FR10 of add-subscription-limit-gate.
 */
public sealed interface RoundEnd {

    /**
     * The terminal result of a stage round or an executor check.
     *
     * @param result the result the engine classifies the round by; never null
     */
    record Executed(ExecutionResult result) implements RoundEnd {}

    /**
     * The outcome of a consult.
     *
     * @param outcome the consult's mapped outcome; never null
     */
    record Consulted(ConsultOutcome outcome) implements RoundEnd {}
}
