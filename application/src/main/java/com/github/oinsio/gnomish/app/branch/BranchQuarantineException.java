package com.github.oinsio.gnomish.app.branch;

import com.github.oinsio.gnomish.domain.branch.BranchShape;
import java.io.Serial;

/**
 * Thrown when a task branch classifies to one of the three shapes no automatic recovery can
 * converge — an unsupported envelope version, unreadable content, or a combination the contract
 * does not recognize — so the run stops instead of guessing what the branch means (FR15).
 *
 * <p>These shapes bypass the recovery budget by design: retrying a branch whose content cannot be
 * read produces the same unreadable content, so the first classification is the decision. What a
 * human needs is the diagnosis, which the shape carries and this message quotes.
 *
 * <p>A delivered task whose record behind the tip cannot be read stops the same way ({@link
 * #ofDeliveredRecord}): its next read is the same, so it parks once and spends no abort.
 *
 * <p>Implements FR15 of harden-task-branch-contract; NFR-R2, UX2 of model-task-run-aggregate.
 */
public final class BranchQuarantineException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final transient BranchShape shape;

    private final boolean delivered;

    /**
     * @param taskId the task whose branch cannot be recovered; never blank
     * @param shape the classified shape, whose own diagnosis is quoted; never null
     */
    public BranchQuarantineException(String taskId, BranchShape shape) {
        this(
                "the task branch for " + taskId + " classifies as " + BranchShapeDiagnosis.phrase(shape)
                        + ", which no automatic recovery can converge; a human has to look at the branch",
                shape,
                false);
    }

    private BranchQuarantineException(String message, BranchShape shape, boolean delivered) {
        super(message);
        this.shape = shape;
        this.delivered = delivered;
    }

    /**
     * The quarantine of a delivered task whose record cannot be read: the tip is {@code Delivered},
     * only the finish in the tracker is owed, and the {@code Completed} commit that finish is built
     * from holds a file of {@code shape} (design D3 as amended 2026-12-20 of
     * model-task-run-aggregate). Not an abort: the next read of that commit is the same.
     *
     * <p>Implements NFR-R2, UX2 of model-task-run-aggregate.
     *
     * @param taskId the delivered task; never blank
     * @param shape the shape of the file of the completed commit that could not be read; never null
     * @return the exception the take's quarantine park answers; never null
     */
    public static BranchQuarantineException ofDeliveredRecord(String taskId, BranchShape shape) {
        return new BranchQuarantineException(
                "the task branch for " + taskId + " is delivered, but the record of its completed commit"
                        + " classifies as " + BranchShapeDiagnosis.phrase(shape)
                        + ", so its finish in the tracker cannot be posted from it; a human has to close the task",
                shape,
                true);
    }

    /**
     * The shape that stopped the run, so the tracker-facing quarantine report names what was found
     * rather than re-deriving it (NFR-O2).
     *
     * @return the classified shape; never null
     */
    public BranchShape shape() {
        return shape;
    }

    /**
     * Whether the branch is delivered and the shape is that of the record behind its tip, so the
     * report says that only the finish in the tracker is owed (UX2 of model-task-run-aggregate).
     *
     * @return {@code true} for {@link #ofDeliveredRecord}
     */
    public boolean delivered() {
        return delivered;
    }
}
