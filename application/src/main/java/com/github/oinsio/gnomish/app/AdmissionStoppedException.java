package com.github.oinsio.gnomish.app;

import java.io.Serial;

/**
 * Signals that {@code gnomish admit <task>} ended without delivering an admission, after its one
 * line is already on the console (FR22, UX5 of harden-verification-integrity): a refusal — no
 * foreign range, or one that fails the gnome range rule — exits 15, the code a refused {@code take
 * <ref>} has; a pair the command could not push to origin exits 16, the code of a dependency that
 * did not answer. Both follow {@code take}'s table so a script reads one meaning per code; {@link
 * RunExitCodeMapper} maps them, and {@link RunExceptionReporting} adds nothing to the printed line.
 *
 * <p>Implements FR22, UX5 of harden-verification-integrity.
 */
public final class AdmissionStoppedException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /** The exit code of a refused admission: the code of a refused {@code take <ref>}. */
    static final int REFUSED = 15;

    /** The exit code of an admission whose push did not land: the code of an unreachable dependency. */
    static final int UNDELIVERED = 16;

    private final int exitCode;

    private AdmissionStoppedException(String message, int exitCode) {
        super(message);
        this.exitCode = exitCode;
    }

    /** A refusal of {@code taskId}'s admission: nothing moved. */
    static AdmissionStoppedException refused(String taskId) {
        return new AdmissionStoppedException("admission of task " + taskId + " refused", REFUSED);
    }

    /** A pair of {@code taskId} the clone holds and origin does not. */
    static AdmissionStoppedException undelivered(String taskId) {
        return new AdmissionStoppedException("admission of task " + taskId + " not delivered to origin", UNDELIVERED);
    }

    /** The process exit code this stop maps to. */
    int exitCode() {
        return exitCode;
    }
}
