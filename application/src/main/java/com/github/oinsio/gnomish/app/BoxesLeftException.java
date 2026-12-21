package com.github.oinsio.gnomish.app;

import java.io.Serial;

/**
 * The end of a {@code gnomish boxes rm} whose removal left an object of some box (design D21, D22 of
 * model-task-run-aggregate): the report already named each box and the objects left, on standard
 * output, so this carries nothing more for the operator and ends the process with exit code 4
 * ({@link RunExitCodeMapper}).
 *
 * <p>Implements FR19, FR21, UX5 of model-task-run-aggregate.
 */
public final class BoxesLeftException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /** The exit code of a removal that left an object. */
    static final int EXIT_CODE = 4;

    /** @param boxes how many boxes the removal left objects of; at least one */
    BoxesLeftException(long boxes) {
        super("the removal left objects of " + boxes + " box(es)");
    }
}
