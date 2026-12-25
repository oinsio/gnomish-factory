package com.github.oinsio.gnomish.adapter.git.state;

import com.fasterxml.jackson.core.JsonProcessingException;
import java.io.Serial;
import java.io.UncheckedIOException;

/**
 * A {@code .gnomish-task/} state file that does not parse as JSON, or that parses but does not
 * bind to its document's shape: the refusal {@link StateFileVersionGate} raises past the version
 * gate. It stays an {@link UncheckedIOException}, so every reader that catches one today keeps
 * catching it, and its message keeps the file name for a log.
 *
 * <p>The {@link #detail() detail} is the gate's own words, never the parser's message, which may
 * carry an excerpt of the document (NFR-S1 of harden-task-branch-contract).
 *
 * <p>Implements UX2 of model-task-run-aggregate.
 */
public final class UnparsedStateFileException extends UncheckedIOException implements StateFileFault {

    @Serial
    private static final long serialVersionUID = 1L;

    private final String detail;

    /**
     * @param fileName the state file's name, e.g. {@code task.json}; never null
     * @param detail what went wrong, in the gate's words, e.g. {@code malformed JSON}; never null
     * @param cause the parser's failure; never null
     */
    UnparsedStateFileException(String fileName, String detail, JsonProcessingException cause) {
        super(fileName + ": " + detail, cause);
        this.detail = detail;
    }

    @Override
    public String detail() {
        return detail;
    }
}
