package com.github.oinsio.gnomish.app.port.check;

import com.github.oinsio.gnomish.executorcontract.InfrastructureReason;

/**
 * A {@link CheckEnvironmentSource} or a {@link FreshBoxSource} could not serve a check with an
 * environment — the workspace has the wrong shape for the source, or the fresh-box
 * materialization failed. The runner maps it to {@code Verdict.CannotVerify}
 * (an infrastructure failure): the verdict cannot be obtained, no stage
 * attempt is burned.
 *
 * <p>The exception says which failure it is ({@link Unavailability}, design D13 of
 * add-decision-arbiter), and {@link #reasonOf} is the one place that names its infrastructure
 * reason: only a box the container runtime could not create is a failure a repeat may cure. It is a
 * type of the port, so every binding over a source reads the same split.
 *
 * <p>Implements FR13, NFR-R1 of add-sandbox-core; FR11 of add-decision-arbiter.
 */
public class CheckEnvironmentUnavailableException extends RuntimeException {

    /** Which of the failures that leave a check without an environment this one is. */
    public enum Unavailability {
        /** The source cannot serve this workspace, or serves no check at all: a rule a repeat meets again. */
        UNSERVABLE,
        /** The container runtime could not create or materialize the box. */
        BOX_NOT_CREATED,
        /** The box's self-check failed; the box is kept for inspection. */
        SELF_CHECK_FAILED,
        /** The run's law could not be sealed into the environment. */
        LAW_NOT_SEALED
    }

    private final Unavailability unavailability;

    public CheckEnvironmentUnavailableException(Unavailability unavailability, String message) {
        super(message);
        this.unavailability = unavailability;
    }

    public CheckEnvironmentUnavailableException(Unavailability unavailability, String message, Throwable cause) {
        super(message, cause);
        this.unavailability = unavailability;
    }

    /**
     * Which failure left the check without an environment.
     *
     * @return the failure; never null
     */
    public Unavailability unavailability() {
        return unavailability;
    }

    /**
     * The infrastructure reason of a failure to get a check's environment (design D13 of
     * add-decision-arbiter): {@code environment} for a box the container runtime could not create —
     * the one unavailability a repeat may cure — and {@code refused} for everything else, a failed
     * self-check, a law that could not be sealed, an unservable workspace, and any other failure, since
     * a failure in doubt never names {@code environment}.
     *
     * @param failure what the source threw; never null
     * @return the reason; never null
     */
    public static InfrastructureReason reasonOf(RuntimeException failure) {
        return failure instanceof CheckEnvironmentUnavailableException unavailable
                        && unavailable.unavailability == Unavailability.BOX_NOT_CREATED
                ? InfrastructureReason.ENVIRONMENT
                : InfrastructureReason.REFUSED;
    }
}
