package com.github.oinsio.gnomish.domain.engine.port;

import java.io.Serial;

/**
 * A refusal that ends the run, never the round or the check it was met in: raised before a round is
 * recorded, passed through every catch-all of the engine, the check bindings and the stage executors by
 * this type, and classified once, past the engine, by the run's failure dispatch (design D3 of
 * add-subscription-limit-gate).
 *
 * <p>Declared here, beside the engine, because the engine's catch sites rethrow it by this type before
 * they classify anything — the round runner, the verify orchestrator, the consult, and the bindings and
 * stage executors one layer out. A catch-all that turned it into a round's or a check's infrastructure
 * failure would record the round and burn its attempt; one that let it through keeps the round
 * unrecorded, so the next pickup starts the same round under the same attempt number. The supertype is
 * the one name those sites spell, so a further refusal of the kind joins the road by extending it; what
 * the run does with each refusal stays with its classifier, which names the concrete type.
 *
 * <p>Implements FR4 of add-subscription-limit-gate.
 */
public abstract class RunEndingRefusal extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /** @param message the operator's line the refusal is reported with; never null */
    protected RunEndingRefusal(String message) {
        super(message);
    }
}
