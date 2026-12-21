package com.github.oinsio.gnomish.adapter.git.state;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.oinsio.gnomish.app.port.git.UnsupportedStateFileVersionException;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;

/**
 * Shared version gate for reading {@code .gnomish-task/} state files (design
 * D5), used by {@link TaskJsonMapper#readDto(UntrustedText)} and {@link
 * StateJsonMapper#readDto(UntrustedText)}, and the owner of the one version both
 * documents carry, {@link #VERSION}: the two mappers write it and this gate reads
 * by it, so a branch names its format by one number (design D3 of
 * model-task-run-aggregate).
 *
 * <p>Parses the raw JSON only as far as a {@link JsonNode} tree first and
 * checks {@code "version"} before attempting to bind the full DTO shape: a
 * file from an unsupported version may not even bind cleanly to the
 * current record tree, so the version must be known-good before full binding
 * is attempted. Unknown fields elsewhere remain tolerated by {@link
 * TaskStateJson#mapper()}'s {@code FAIL_ON_UNKNOWN_PROPERTIES=false} setting.
 *
 * <p>A DTO that refuses its own content while it is bound (a required field
 * absent) throws a {@link MalformedStateFileException}, which the binder wraps;
 * this gate unwraps it, so the refusal that names the document and the field
 * reaches the reader as it was raised.
 *
 * <p>Implements FR4 of add-git-workflow; FR4 of model-task-run-aggregate.
 */
final class StateFileVersionGate {

    /**
     * The version of the task branch format, which {@code task.json} and {@code state.json} carry
     * and the only one this build reads: 2 since release 0.2.0, which records the stage visit
     * (design D3, D15 of model-task-run-aggregate). Release 0.1.0 wrote 1.
     */
    static final int VERSION = 2;

    private StateFileVersionGate() {}

    /**
     * Version-gates {@code json}, then binds it into {@code dtoType}.
     *
     * @param mapper the configured mapper to parse and bind with
     * @param fileName the state file's name for error messages, e.g. {@code
     *     "task.json"}
     * @param json the raw JSON text, e.g. read from a {@code git show} blob
     * @param dtoType the DTO record type to bind the full document into
     * @param <T> the DTO type
     * @return the parsed and bound DTO
     * @throws UnsupportedStateFileVersionException if {@code "version"} is
     *     missing or does not equal {@link #VERSION}
     * @throws MalformedStateFileException if the bound DTO refuses its content
     * @throws UnparsedStateFileException if {@code json} is not valid JSON or does not
     *     bind to {@code dtoType} once past the version gate
     */
    static <T> T readGated(ObjectMapper mapper, String fileName, String json, Class<T> dtoType) {
        JsonNode root = readTree(mapper, fileName, json);
        JsonNode versionNode = root.get("version");
        int foundVersion = versionNode == null || !versionNode.canConvertToInt() ? -1 : versionNode.asInt();
        if (foundVersion != VERSION) {
            throw new UnsupportedStateFileVersionException(fileName, foundVersion, VERSION);
        }
        return bind(mapper, fileName, json, dtoType);
    }

    private static JsonNode readTree(ObjectMapper mapper, String fileName, String json) {
        try {
            return mapper.readTree(json);
        } catch (JsonProcessingException e) {
            throw new UnparsedStateFileException(fileName, "malformed JSON", e);
        }
    }

    private static <T> T bind(ObjectMapper mapper, String fileName, String json, Class<T> dtoType) {
        try {
            return mapper.readValue(json, dtoType);
        } catch (JsonProcessingException e) {
            if (e.getCause() instanceof MalformedStateFileException refused) {
                throw refused;
            }
            throw new UnparsedStateFileException(fileName, "failed to bind " + dtoType.getSimpleName(), e);
        }
    }
}
