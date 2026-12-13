package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper;
import com.github.oinsio.gnomish.adapter.git.state.TaskStateJson;
import com.github.oinsio.gnomish.adapter.git.state.TraceLineWriter;
import com.github.oinsio.gnomish.domain.engine.AttemptKey;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.domain.engine.ToolTrace;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Renders the two factory-authored documents a sandboxed round's record carries — {@code
 * state.json} and the round's trace file — into the exact bytes that become blobs of the state
 * commit, built from objects in the factory clone (design D19 of harden-verification-integrity), and
 * of a pending commit. Keeping the rendering here is what lets {@link EnvironmentAttemptPersistence}
 * hold nothing but the durable sequence: it never sees a DTO, a mapper or a charset.
 *
 * <p>{@code state.json} is rendered from the engine state alone: it carries no denial read position,
 * and nothing is carried forward from the registered commit's document (FR10 of
 * fix-egress-denial-channel, design D10).
 *
 * <p>Implements FR21 of add-sandbox-core; FR8 of harden-verification-integrity; FR10 of
 * fix-egress-denial-channel.
 */
final class EnvironmentRoundDocuments {

    private EnvironmentRoundDocuments() {}

    /**
     * Renders {@code state.json} for one round's state commit, or for an open round's pending commit
     * (design D21 of migrate-verify-to-executor-contract).
     *
     * @param taskId the task being persisted, for the failure message
     * @param key the round whose state is being rendered, for the failure message
     * @param state the round's engine state
     * @return the {@code state.json} bytes
     * @throws GitPersistFailedException if the state cannot be serialized
     */
    static byte[] state(String taskId, AttemptKey key, TaskState state) {
        try {
            return TaskStateJson.mapper()
                    .writeValueAsString(StateJsonMapper.toDto(state))
                    .getBytes(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new GitPersistFailedException(taskId, key.stage(), key.attempt(), "serializing state.json", e);
        }
    }

    /**
     * Renders the round's trace file as the bytes its blob carries. The content
     * itself is {@link TraceLineWriter#render(ToolTrace)}'s, the same renderer the host medium
     * writes to a worktree through, so only the encoding is decided here.
     *
     * @param trace the round's tool calls
     * @return the trace file's bytes, one rendered line per call
     */
    static byte[] trace(ToolTrace trace) {
        return TraceLineWriter.render(trace).getBytes(StandardCharsets.UTF_8);
    }
}
