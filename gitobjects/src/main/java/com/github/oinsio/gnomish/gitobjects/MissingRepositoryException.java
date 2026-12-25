package com.github.oinsio.gnomish.gitobjects;

import java.io.Serial;

/**
 * There is no git dir where the library was opened, so no git command could be launched: the path does
 * not exist, or it is a file, as {@code .git} is in a linked worktree. A git dir that exists and that
 * git cannot read is another failure, a plain {@link GitObjectsException}, because git answers a
 * damaged repository and a directory that holds none alike.
 *
 * <p>Implements FR12 of fix-torn-pair-read.
 */
public final class MissingRepositoryException extends GitObjectsException {

    @Serial
    private static final long serialVersionUID = 1L;

    public MissingRepositoryException(String message, Throwable cause) {
        super(message, cause);
    }
}
