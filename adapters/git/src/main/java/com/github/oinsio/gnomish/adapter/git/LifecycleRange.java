package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.adapter.git.FactoryRegisterRead.RegisterReading;
import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException;
import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException;
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent;
import com.github.oinsio.gnomish.gitobjects.ObjectId;
import java.nio.file.Path;

/**
 * What a lifecycle commit of the factory clone stands on (design D22, D26 of
 * harden-verification-integrity): the pair read once ({@link FactoryRegisterRead#at}) and the range
 * above the register judged for that reading ({@link JudgedRange}), before anything is built. A
 * lifecycle commit admits no gnome content, but it moves the register over whatever range stands
 * above it — a mid-round admission a kill left open, or a range the clone took from origin — so it
 * owes the same judgement as the closing admission.
 *
 * <p>A range that fails is the boundary violation, thrown before anything lands; nothing catches it
 * by type, so a resume's lifecycle commit ends the task through the crash arm of the abort protocol.
 * Its {@code Aborted} outcome is the one commit that closes such a range ({@link #ofOutcome}).
 *
 * <p>Implements FR18, FR19 of harden-verification-integrity.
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
     * @throws GitTaskRepositoryException if the pair could not be read or judged, or takes no closing
     *     commit
     */
    Closing judged(String taskId, TaskLifecycleEvent event) {
        return closing(taskId, event, false);
    }

    /**
     * As {@link #judged}, for the outcome commit: an {@code Aborted} outcome closes a range that
     * failed as {@link JudgedRange#refused}, taking nothing from it; any other outcome cannot.
     */
    Closing ofOutcome(String taskId, TaskLifecycleEvent event) {
        return closing(taskId, event, event == TaskLifecycleEvent.ABORTED);
    }

    private Closing closing(String taskId, TaskLifecycleEvent event, boolean abort) {
        RegisterReading reading = read(runner, cloneDir, taskId, event);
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
     * One reading of {@code taskId}'s pair in {@code repo}, a failed read refused as the lifecycle
     * write it was for.
     */
    static RegisterReading read(GitRunner runner, Path repo, String taskId, TaskLifecycleEvent event) {
        try {
            return new FactoryRegisterRead(runner).at(repo, taskId, TaskBranchRefs.head(taskId));
        } catch (BranchTipUnavailableException unread) {
            throw new GitTaskRepositoryException(taskId, event, "locating task branch", unread);
        }
    }
}
