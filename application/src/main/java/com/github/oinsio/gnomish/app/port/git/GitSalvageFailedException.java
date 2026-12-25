package com.github.oinsio.gnomish.app.port.git;

import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.io.Serial;

/**
 * Thrown when {@code WorktreeSalvage#salvage} cannot durably commit an interrupted round's
 * uncommitted leftovers: the task's pair cannot be read, or a git step of the salvage exits
 * non-zero. Mirrors {@code GitPersistFailedException}'s "never swallow a failed commit" contract,
 * scoped to the salvage commit rather than a round commit.
 *
 * <p>Implements FR10 of add-git-workflow; FR8, UX2 of fix-torn-pair-read.
 */
public final class GitSalvageFailedException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * @param taskId the task whose leftovers could not be salvaged
     * @param reason what failed, e.g. {@code "git add -A"} or {@code "git commit"}
     * @param detail the failing command's captured stderr; may be blank
     */
    public GitSalvageFailedException(String taskId, String reason, UntrustedText detail) {
        super("failed to salvage uncommitted leftovers for taskId \"" + taskId + "\" (" + reason + "): " + detail);
    }

    /**
     * The salvage a reading of which git refused: the pair, or the tree of the registered commit. The message carries the refusal's own text, that is the
     * git command, how it ended and its words, because the operator is shown messages and not causes.
     *
     * @param taskId the task whose leftovers could not be salvaged
     * @param step the git command that failed
     * @param unread the refusal of the read, kept as the cause
     * @return the failure to throw
     */
    public static GitSalvageFailedException unread(String taskId, String step, BranchTipUnavailableException unread) {
        var failure = new GitSalvageFailedException(
                taskId, step, UntrustedText.factory("task branch read: " + unread.getMessage()));
        failure.initCause(unread);
        return failure;
    }
}
