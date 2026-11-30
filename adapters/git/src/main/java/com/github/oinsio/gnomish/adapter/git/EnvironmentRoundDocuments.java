package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.adapter.git.state.EgressCursorDto;
import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper;
import com.github.oinsio.gnomish.adapter.git.state.TaskStateJson;
import com.github.oinsio.gnomish.adapter.git.state.TraceLineWriter;
import com.github.oinsio.gnomish.domain.engine.AttemptKey;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.domain.engine.ToolTrace;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.jspecify.annotations.Nullable;

/**
 * Renders the two factory-authored documents a sandboxed round's record carries — {@code
 * state.json} and the round's trace file — into the exact bytes that become blobs of the state
 * commit, built from objects in the factory clone (design D19 of harden-verification-integrity), and
 * of a pending commit. Keeping the rendering here is what lets {@link EnvironmentAttemptPersistence}
 * hold nothing but the durable sequence: it never sees a DTO, a mapper or a charset.
 *
 * <p>{@code state.json} carries a denial cursor (FR5 of fix-denial-report-attachment): on the state
 * commit the position the round box's own {@code readDenials} left behind (design D7 of
 * fix-denial-attribution-durability) — asking does not advance it, so the cursor delimits exactly the
 * denials the state beside it records; with no round box recorded, and on a pending commit, the
 * registered commit's cursor carried forward ({@link #state}). Either way it can lag the record, never lead it.
 *
 * <p>Implements FR21 of add-sandbox-core; FR5 of fix-denial-report-attachment; FR8 of
 * harden-verification-integrity.
 */
final class EnvironmentRoundDocuments {

    private EnvironmentRoundDocuments() {}

    /**
     * Renders {@code state.json} for one round's state commit, or for an open round's pending commit
     * (design D21 of migrate-verify-to-executor-contract), which carries the registered commit's
     * cursor unchanged: the round's denials are not on the state yet, so a cursor past them would
     * lead the record and a resume would never replay them.
     *
     * @param taskId the task being persisted, for the failure message
     * @param key the round whose state is being rendered, for the failure message
     * @param state the round's engine state
     * @param cursor the denial cursor the commit carries, or {@code null}
     * @return the {@code state.json} bytes
     * @throws GitPersistFailedException if the state cannot be serialized
     */
    static byte[] state(String taskId, AttemptKey key, TaskState state, @Nullable EgressCursorDto cursor) {
        return render(taskId, key, state, cursor);
    }

    private static byte[] render(String taskId, AttemptKey key, TaskState state, @Nullable EgressCursorDto cursor) {
        try {
            return TaskStateJson.mapper()
                    .writeValueAsString(StateJsonMapper.toDto(state, cursor))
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
