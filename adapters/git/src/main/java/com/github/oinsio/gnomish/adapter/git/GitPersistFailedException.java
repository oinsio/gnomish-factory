package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException;
import com.github.oinsio.gnomish.domain.engine.AttemptKey;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.io.Serial;

/**
 * Thrown when {@link GitAttemptPersistence} cannot durably commit a round: writing {@code
 * state.json} or {@code trace.jsonl} fails, {@code git add -A} exits non-zero, or {@code git
 * commit} exits non-zero. The engine's {@code AttemptPersistence} port is strict — a failed
 * persist must never return silently — so every such failure surfaces as this unchecked
 * exception, carrying the taskId, the attempt's stage/round, and (when available) the failing
 * git command's captured stderr for diagnosis.
 *
 * <p>Implements FR2, NFR-R1 of add-git-workflow; FR8, UX2 of fix-torn-pair-read.
 */
public final class GitPersistFailedException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * @param taskId the task whose round could not be persisted
     * @param stage the attempt's stage
     * @param round the attempt's round number
     * @param reason what failed, e.g. {@code "git add -A"} or {@code "writing state.json"}
     * @param detail the failing command's captured stderr, or the underlying exception's
     *     message; may be blank
     */
    public GitPersistFailedException(String taskId, String stage, int round, String reason, UntrustedText detail) {
        super("failed to persist round " + stage + "#" + round + " for taskId \"" + taskId + "\" (" + reason + "): "
                + detail);
    }

    /**
     * @param taskId the task whose round could not be persisted
     * @param stage the attempt's stage
     * @param round the attempt's round number
     * @param reason what failed
     * @param cause the underlying exception
     */
    public GitPersistFailedException(String taskId, String stage, int round, String reason, Throwable cause) {
        super(
                "failed to persist round " + stage + "#" + round + " for taskId \"" + taskId + "\" (" + reason + ")",
                cause);
    }

    /**
     * The round a reading of which git refused: the pair, or the tree of the registered commit ({@link
     * WriteReading}). The message carries the refusal's own text, that is the
     * git command, how it ended and its words, because the operator is shown messages and not causes.
     *
     * @param key the attempt that could not be persisted
     * @param step the git command that failed
     * @param unread the refusal of the read, kept as the cause
     * @return the failure to throw
     */
    static GitPersistFailedException unread(AttemptKey key, String step, BranchTipUnavailableException unread) {
        var failure = new GitPersistFailedException(
                key.taskId(),
                key.stage(),
                key.attempt(),
                step,
                UntrustedText.factory("task branch read: " + unread.getMessage()));
        failure.initCause(unread);
        return failure;
    }
}
