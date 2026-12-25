package com.github.oinsio.gnomish.app.port.git;

import com.github.oinsio.gnomish.domain.branch.BranchShape;

/**
 * What {@link TaskBranchGit#readDelivered} found behind a delivered tip: the record of the {@code
 * Completed} commit, or the shape the branch shape classifier names for the file of that commit
 * that could not be read (design D3 as amended 2026-12-20 of model-task-run-aggregate). A {@code
 * Delivered} tip carries no envelope, so the classifier never meets the version or the content of
 * these files; this answer is where a reader of the record learns of them.
 *
 * <p>Sealed, so a consumer does not compile until it answers both arms (the D12 row of
 * {@code readDelivered}). A commit that carries no state files, and an origin that could not be
 * asked, are not arms: they keep their exceptions.
 *
 * <p>Implements NFR-R2, UX2 of model-task-run-aggregate.
 */
public sealed interface DeliveredRecord {

    /**
     * The record was read.
     *
     * @param state the delivered context and final state; never null
     */
    record Read(DeliveredBranchState state) implements DeliveredRecord {}

    /**
     * A file of the {@code Completed} commit could not be read.
     *
     * @param shape the classifier's shape for that file: {@link BranchShape.UnsupportedVersion} or
     *     {@link BranchShape.Corrupt}, with the diagnosis that names the file; never null
     */
    record Unreadable(BranchShape shape) implements DeliveredRecord {

        /** Refuses a shape that does not describe an unreadable file. */
        public Unreadable {
            if (!(shape instanceof BranchShape.UnsupportedVersion || shape instanceof BranchShape.Corrupt)) {
                throw new IllegalArgumentException(
                        "an unreadable delivered record is UnsupportedVersion or Corrupt, not "
                                + shape.getClass().getSimpleName());
            }
        }
    }
}
