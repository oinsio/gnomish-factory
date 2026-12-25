package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.git.TaskIdSanitizer;
import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException;
import java.nio.file.Path;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The host mode's entry into the touchpoint reconciliation (FR3 of fix-lifecycle-push): resolves
 * the task branch's local tip with the worktree-side reader — the branch ref in the factory clone,
 * which is what a host run's commits advance — and hands it to the shared {@link
 * OriginReconciliation}. Container mode does not go through here: it resolves its own tip through
 * {@code GitObjects.ref} and calls the same check directly (design D3).
 *
 * <p>A branch that does not exist locally has no tip to deliver, so the check is skipped entirely.
 * A branch the clone could not read is skipped too, with a trace: like everything on this path, it
 * never throws.
 *
 * <p>Implements FR3 of fix-lifecycle-push; FR12 of fix-torn-pair-read.
 */
final class TaskBranchReconciliation {

    private static final Logger log = LoggerFactory.getLogger(TaskBranchReconciliation.class);

    private final LocalBranchTip localTip;
    private final OriginReconciliation reconciliation;

    TaskBranchReconciliation(GitRunner runner) {
        this.localTip = new LocalBranchTip(runner);
        this.reconciliation = new OriginReconciliation(runner);
    }

    /**
     * Runs the reconciliation for {@code taskId}'s branch in {@code cloneDir}.
     *
     * @param cloneDir the clone the branch lives in; never null
     * @param taskId the tracker's original taskId; never blank
     * @param touchpoint what triggered the check, for log context; never blank
     */
    void reconcile(Path cloneDir, String taskId, String touchpoint) {
        String branch = TaskIdSanitizer.branchName(taskId);
        Optional<String> tip;
        try {
            tip = localTip.read(cloneDir, taskId);
        } catch (BranchTipUnavailableException unread) {
            log.debug(
                    "origin reconciliation had no local tip to compare: taskId={}, branch={}, touchpoint={}",
                    taskId,
                    branch,
                    touchpoint,
                    unread);
            return;
        }
        tip.ifPresent(commit -> reconciliation.reconcile(taskId, touchpoint, cloneDir, branch, commit));
    }
}
