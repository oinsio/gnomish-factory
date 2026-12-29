package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.io.Serial;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Thrown by {@link CheckpointApproval} when a reply at a gate opens with a line that begins with
 * {@code signal} and gives no signal the gate's stage takes from a human (row 23 of
 * add-signal-transitions' state table): the gate was not approved and nothing was written. It carries
 * the line, so {@code run} names it in a usage error and {@code take} in the report it parks the
 * checkpoint again with, and neither reads the reply a second time. It also carries what the law lost
 * at the gate, when it lost something: no text without a signal approves such a checkpoint, and neither
 * message may promise that one does (design D25). The one warning is already written.
 *
 * <p>Implements FR10, NFR-S2 of add-signal-transitions.
 */
public final class GateReplyRefusedException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final transient UntrustedText openingLine;
    private final transient EscalationReport.@Nullable PipelineMismatch mismatch;

    /**
     * @param taskId the task whose gate stays closed; never blank
     * @param openingLine the reply's first line, minted in the family of its medium; never null
     * @param mismatch what the law no longer holds of what the gate rests on; empty when the gate can be
     *     approved
     * @param refusal the refusal of the write; never null
     */
    public GateReplyRefusedException(
            String taskId,
            UntrustedText openingLine,
            Optional<EscalationReport.PipelineMismatch> mismatch,
            RuntimeException refusal) {
        super(
                "the reply at the gate of task \"" + taskId + "\" opens with '" + openingLine.forLog()
                        + "', which gives no signal",
                refusal);
        this.openingLine = openingLine;
        this.mismatch = mismatch.orElse(null);
    }

    /** The line the reply opened with, one line; never null. */
    UntrustedText openingLine() {
        return openingLine;
    }

    /** What the law no longer holds of what the gate rests on; empty when the gate can be approved. */
    Optional<EscalationReport.PipelineMismatch> mismatch() {
        return Optional.ofNullable(mismatch);
    }

    /**
     * The usage error {@code run --resume} ends with (exit 2): the line, and that nothing was written.
     *
     * @param taskId the resumed task, as the branch records it; never blank
     */
    UsageException asUsageError(String taskId) {
        return new UsageException("--decision opens with '" + openingLine.forLog()
                + "', which gives no signal a human may give at the checkpoint of task \"" + taskId
                + "\": the checkpoint was not approved and nothing was written. Correct the line, "
                + (mismatch == null
                        ? "or give a text that does not begin with the word 'signal' to approve the checkpoint"
                        : "or fix the pipeline first: it no longer holds what the checkpoint rests on, so a text without"
                                + " a signal does not approve it"));
    }
}
