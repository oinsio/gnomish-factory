package com.github.oinsio.gnomish.app;

import java.io.Serial;

/**
 * The task's own record is in a state no path of the factory writes, so the run cannot continue: a
 * file of the record is absent at a commit this run made ({@link AbsentEnvelope}), or the recorded
 * outcome is {@code escalated} and no escalation is recorded with it ({@link GitResumeContinuation},
 * {@link ContainerResumeOutcomes}). A law that changed under a recorded task is not such a state: it
 * is an escalation and parks the task (D25 of add-signal-transitions).
 *
 * <p>Unchecked: {@link RunExitCodeMapper} maps this type to the internal-error exit code (1)
 * (design D10).
 *
 * <p>Implements FR9, D8 of add-manual-run.
 */
public final class InternalErrorException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * @param message the operator's line: the task, and what its record lacks
     */
    public InternalErrorException(String message) {
        super(message);
    }
}
