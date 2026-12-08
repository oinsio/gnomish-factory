package com.github.oinsio.gnomish.executorcontract;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Optional;

/**
 * Why a {@code failed/infrastructure} result failed, named by the component that observed the
 * failure (design D13 of add-decision-arbiter): the closed vocabulary a reader decides on instead of
 * guessing from the free-text reason. Only factory code names {@link #ENVIRONMENT}: {@link
 * ResultReading} reads it from an executor's own result file as no reason, since the one ground for
 * repeating a request is that the factory itself saw its own box fail. {@link #QUOTA} and {@link
 * #CREDIT}, the two provider holds, are kept from an executor's own file: the executor is the only
 * component that sees its provider's answer (design D2 of add-subscription-limit-gate).
 * Unknown-token arm: an unknown token reads as no reason, never as a failure of the read. The reason
 * is carried on the contract's result only and is no field of the engine's.
 *
 * <p>Implements FR11 of add-decision-arbiter; FR3 of add-subscription-limit-gate.
 */
public enum InfrastructureReason implements WireToken {
    /**
     * The container runtime could not create the request's box, or the box's guard was not running
     * around the request.
     */
    ENVIRONMENT("environment"),
    /** The request ended with no result the factory could read or verify. */
    NO_RESULT("no-result"),
    /** A time bound the factory enforces ended the run. */
    DEADLINE("deadline"),
    /** A rule, or a failed protection check, that a repeat would meet again or a human must inspect. */
    REFUSED("refused"),
    /** A provider hold: the provider's account is out of a quota that resets by itself. */
    QUOTA("quota"),
    /** A provider hold: the provider's account is out of prepaid credit. */
    CREDIT("credit");

    private final String wire;

    InfrastructureReason(String wire) {
        this.wire = wire;
    }

    @Override
    @JsonValue
    public String wire() {
        return wire;
    }

    /** The reason {@code token} names, or empty for a token outside the set. */
    public static Optional<InfrastructureReason> fromWire(String token) {
        return WireToken.lookup(values(), token);
    }
}
