package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.adapter.git.FactoryRegisterRead.RegisterReading;
import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException;
import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException;
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent;
import com.github.oinsio.gnomish.gitobjects.ObjectId;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.file.Path;

/**
 * What a lifecycle commit of the factory clone stands on (design D22, D26 of
 * harden-verification-integrity): the pair read once ({@link WriteReading#begin}) and the range
 * above the register judged for that reading ({@link JudgedRange}), before anything is built. A
 * lifecycle commit admits no gnome content, but it moves the register over whatever range stands
 * above it — a mid-round admission a kill left open, or a range the clone took from origin — so it
 * owes the same judgement as the closing admission.
 *
 * <p>A range that fails is the boundary violation, thrown before anything lands: raised by a resume's
 * lifecycle commit it reaches the claimed run's failure dispatch as its port type, which parks the
 * task (design D28 rule 4), and the operator's admission answers it as a refusal (design D27).
 * Its {@code Aborted} outcome is the one commit that closes such a range ({@link #ofOutcome}).
 *
 * <p>Implements FR18, FR19, FR22 of harden-verification-integrity; FR8, UX2 of fix-torn-pair-read.
 */
final class LifecycleRange {

    /**
     * The pair a lifecycle commit lands on, and the judgement made for it.
     *
     * @param reading the pair as read
     * @param judged the judgement of the range above its register
     */
    record Closing(RegisterReading reading, JudgedRange judged) {

        /** The tip the commit stands on. */
        ObjectId tip() {
            return ObjectId.of(reading.tip());
        }

        /** The registered commit, where the envelope the commit rewrites is read. */
        ObjectId registered() {
            return ObjectId.of(reading.registered().orElseThrow().id());
        }
    }

    private final GitRunner runner;
    private final Path cloneDir;
    private final GnomeRangeInspection inspection;

    /**
     * @param runner the git subprocess seam
     * @param cloneDir the factory clone the task branch and its register live in
     */
    LifecycleRange(GitRunner runner, Path cloneDir) {
        this.runner = runner;
        this.cloneDir = cloneDir;
        this.inspection = new GnomeRangeInspection(runner, cloneDir);
    }

    /**
     * The pair of {@code taskId}, its range judged.
     *
     * @throws RoundBoundaryViolationException if a commit of the range breaks the gnome range rule
     * @throws GitTaskRepositoryException if git refused the pair's read, or the pair could not be judged,
     *     or it takes no closing commit
     * @throws BranchTipUnavailableException if the pair's read was cut off
     */
    Closing judged(String taskId, TaskLifecycleEvent event) {
        return judged(taskId, event, read(runner, cloneDir, taskId, event));
    }

    /**
     * As {@link #judged(String, TaskLifecycleEvent)}, over a reading the caller already made, so a
     * decision taken on that reading and the commit it leads to stand on one read of the pair
     * ({@code crash-consistency.md} item 14): the operator's admission classifies the reading it
     * then closes (design D27 of harden-verification-integrity).
     */
    Closing judged(String taskId, TaskLifecycleEvent event, RegisterReading reading) {
        return closing(taskId, event, false, reading);
    }

    /**
     * As {@link #judged}, for the outcome commit: an {@code Aborted} outcome closes a range that
     * failed as {@link JudgedRange#refused}, taking nothing from it; any other outcome cannot.
     */
    Closing ofOutcome(String taskId, TaskLifecycleEvent event) {
        return closing(taskId, event, event == TaskLifecycleEvent.ABORTED, read(runner, cloneDir, taskId, event));
    }

    private Closing closing(String taskId, TaskLifecycleEvent event, boolean abort, RegisterReading reading) {
        return switch (JudgedRange.over(inspection, reading)) {
            case JudgedRange.Judgement.Passed passed -> new Closing(reading, passed.range());
            case JudgedRange.Judgement.Violated ignored
            when abort -> new Closing(reading, JudgedRange.refused(reading));
            case JudgedRange.Judgement.Violated violated ->
                throw new RoundBoundaryViolationException(taskId, violated.reason());
            case JudgedRange.Judgement.CannotVerify cannot ->
                throw new GitTaskRepositoryException(
                        taskId, event, "judging the range above the register", cannot.evidence());
            case JudgedRange.Judgement.Unlandable unlandable ->
                throw new GitTaskRepositoryException(
                        taskId, event, "the pair takes no lifecycle commit", unlandable.pair());
        };
    }

    /**
     * One reading of {@code taskId}'s pair in {@code repo}, stated by the rule of {@link WriteReading}: a
     * read git refused fails the lifecycle write it was for.
     *
     * @throws GitTaskRepositoryException if git refused the read
     * @throws BranchTipUnavailableException if the read was cut off
     */
    static RegisterReading read(GitRunner runner, Path repo, String taskId, TaskLifecycleEvent event) {
        return WriteReading.begin(
                runner,
                repo,
                taskId,
                (step, unread) -> GitTaskRepositoryException.unread(taskId, event, "locating task branch", unread));
    }

    /**
     * The registered commit of a reading a host lifecycle write began with: where it reads both
     * documents and restores the factory-owned paths from (FR8, design D7 of fix-torn-pair-read).
     *
     * @throws GitTaskRepositoryException if the clone holds no register of the task
     */
    static RegisteredCommit registeredOf(RegisterReading reading, String taskId, TaskLifecycleEvent event) {
        return reading.registered()
                .orElseThrow(() -> new GitTaskRepositoryException(
                        taskId,
                        event,
                        "reading the task's register",
                        UntrustedText.factory("the clone holds no factory register of the task")));
    }
}
