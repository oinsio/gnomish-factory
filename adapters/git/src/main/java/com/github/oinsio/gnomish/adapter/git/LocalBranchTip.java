package com.github.oinsio.gnomish.adapter.git;

import java.nio.file.Path;
import java.util.Optional;

/**
 * Reads the commit a task branch points at in the factory clone — the host-side local tip the
 * touchpoint reconciliation and the park fence both compare against what {@code origin} holds
 * (FR3, FR4 of fix-lifecycle-push). Shared by {@link TaskBranchReconciliation} and {@link
 * ParkDeliveryFence} so the read exists once; container mode uses its own bare-object reader
 * instead (design D3).
 *
 * <p>A branch that does not exist locally reads as empty rather than as a failure: there is
 * nothing to deliver, which is a normal answer for a task whose branch lives only on the remote. A
 * clone that could not say whether it holds the branch is a refusal, never empty ({@link RefLookup};
 * FR12 of fix-torn-pair-read).
 */
// Not a record: this is a behavior-bearing reader over the git seam (a collaborator, not immutable
// data), kept as a plain final class for parity with its siblings in this package.
@SuppressWarnings("ClassCanBeRecord")
final class LocalBranchTip {

    private final RefLookup refs;

    LocalBranchTip(GitRunner runner) {
        this.refs = new RefLookup(runner);
    }

    /**
     * Returns the branch's local tip, or empty when the clone has no such branch.
     *
     * @param repo the clone to read the branch ref from; never null
     * @param taskId the tracker's original taskId, whose task branch head is read; never blank
     * @return the branch's local tip, or empty when the clone has no such branch
     * @throws com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException if the
     *     clone could not say whether it holds the branch, or at which commit
     */
    Optional<String> read(Path repo, String taskId) {
        return refs.id(repo, TaskBranchRefs.head(taskId));
    }
}
