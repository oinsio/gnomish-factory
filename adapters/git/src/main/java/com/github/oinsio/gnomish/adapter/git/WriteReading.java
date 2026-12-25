package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.adapter.git.FactoryRegisterRead.RegisterReading;
import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException;
import java.nio.file.Path;
import java.util.function.Supplier;

/**
 * The reading of a task's pair a factory write begins with (design D7 of fix-torn-pair-read). A write
 * takes it before it looks at anything the register names, and lands its commit under it, so a pair
 * that moved in between lands nothing.
 *
 * <p>It also owns what a refused reading means to the write ({@link #answered}). A write begins with two
 * readings: the pair ({@link #begin}) and the tree of the registered commit ({@link
 * EnvelopeRestore#restore}). How the reading ended decides, and neither refusal is ever read as
 * "absent":
 *
 * <ul>
 *   <li>A reading that was cut off, by a deadline or a stop, established nothing. The bare {@link
 *       BranchTipUnavailableException} leaves the write (NFR-R2 of fix-envelope-medium).
 *   <li>A reading git refused after running to its own exit is a failed step of the write. The write's
 *       own failure leaves it, with the refusal as its cause; each writer states its type ({@link
 *       Refusal}).
 * </ul>
 *
 * <p>Implements FR8, UX2 of fix-torn-pair-read; NFR-R2 of fix-envelope-medium.
 */
final class WriteReading {

    /** How one writer states that git refused a reading the write begins with. */
    @FunctionalInterface
    interface Refusal {

        /**
         * The writer's failure for one refused read.
         *
         * @param step the git command that failed, with the ref or the commit it was asked for
         * @param unread the refusal of the read, which carries git's own words
         * @return the writer's failure, with {@code unread} as its cause
         */
        RuntimeException of(String step, BranchTipUnavailableException unread);
    }

    private WriteReading() {}

    /**
     * Reads the pair of {@code taskId} once.
     *
     * @param runner the git subprocess seam
     * @param repo the clone, or a worktree of it
     * @param taskId the tracker's original taskId
     * @param refusal the writer's failure for a reading git refused
     * @return the pair the write stands on
     * @throws BranchTipUnavailableException if the reading was cut off
     */
    static RegisterReading begin(GitRunner runner, Path repo, String taskId, Refusal refusal) {
        String head = TaskBranchRefs.head(taskId);
        return answered(
                "git " + ShownPair.COMMAND + " " + head,
                refusal,
                () -> new FactoryRegisterRead(runner).at(repo, taskId, head));
    }

    /**
     * What {@code reading} answered, a refused one stated by the rule of this class.
     *
     * @param step the git command the reading runs, with the ref or the commit it is asked for
     * @param refusal the writer's failure for a reading git refused
     * @param reading one of the two readings a write begins with
     * @param <T> what the reading answers
     * @return the answer
     * @throws BranchTipUnavailableException if the reading was cut off
     */
    static <T> T answered(String step, Refusal refusal, Supplier<T> reading) {
        try {
            return reading.get();
        } catch (BranchTipUnavailableException unread) {
            if (unread.cutOff().isPresent()) {
                throw unread;
            }
            throw refusal.of(step, unread);
        }
    }
}
