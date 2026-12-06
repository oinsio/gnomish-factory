package com.github.oinsio.gnomish.app.branch;

import com.github.oinsio.gnomish.app.port.git.TaskBranchGit;
import com.github.oinsio.gnomish.domain.branch.BranchShape;
import java.nio.file.Path;

/**
 * The one recovery owner of a foreign range on the resume path: the classification read right
 * after a resume's reconcile with origin and before its resume-start push or any write (design D28
 * rule 2 of harden-verification-integrity). The pickup's first classification is taken before the
 * reconcile, so a push not yet fetched is missing from it and a range the operator has since removed
 * at origin is still in it; this read is the one that decides.
 *
 * <p>It throws for {@link BranchShape.ForeignRange} and for nothing else: every other shape is
 * already owned by the route that brought the resume here. In a claimed run the quarantine arm
 * takes the exception and parks the task for a human with no lifecycle commit, no round and no
 * abort counted; in {@code run} it ends the command under an exit code of its own. Its three
 * callers — the host and container resume bootstraps of {@code take} and the container resume of
 * {@code run} (the host {@code run --resume} shares the host bootstrap) — are pinned by an
 * architecture spec in {@code :bootstrap}.
 *
 * <p>Implements FR23 of harden-verification-integrity.
 */
public final class ForeignRangeGate {

    private ForeignRangeGate() {}

    /**
     * Classifies {@code taskId}'s branch as the reconcile left it and refuses a foreign range.
     *
     * @param branches the task-branch port the resume reconciled through; never null
     * @param cloneDir the clone the task branch lives in
     * @param taskId the tracker's original taskId
     * @return the branch's shape after the reconcile, never a {@link BranchShape.ForeignRange}
     * @throws BranchQuarantineException if the branch classifies as a foreign range
     */
    public static BranchShape afterReconcile(TaskBranchGit branches, Path cloneDir, String taskId) {
        BranchShape shape = branches.classifyShape(cloneDir, taskId);
        if (shape instanceof BranchShape.ForeignRange) {
            throw new BranchQuarantineException(taskId, shape);
        }
        return shape;
    }
}
