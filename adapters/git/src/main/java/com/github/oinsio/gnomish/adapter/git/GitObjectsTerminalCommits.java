package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.adapter.git.state.InterruptedRoundDenials;
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonDto;
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent;
import com.github.oinsio.gnomish.domain.branch.EnvelopePaths;
import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.gitobjects.GitObjects;
import com.github.oinsio.gnomish.gitobjects.ObjectId;
import com.github.oinsio.gnomish.gitobjects.TreeEdit;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The two tail commits of a terminal transition, built factory-side over bare objects (FR10 of
 * harden-task-branch-contract): the receipt that clears a park's "terminal write pending" marker,
 * and the destructive cleanup commit that strips {@code .gnomish-task/} from a completed tip.
 * Extracted from {@link GitObjectsTaskRepository} for file size; the repositories still own ref
 * resolution.
 *
 * <p>{@link #cleanUp} is the one writer of the cleanup commit on both media (design D8 of
 * fix-terminal-receipt-convergence): {@link GitObjectsTaskRepository#finishCleanup} calls it in
 * container mode, {@link GitTaskRepository#finishCleanup} on the host, over the host clone's own
 * {@code .git}. It needs no worktree, takes no index lock, and decides between two writers at the
 * ref transaction's compare-and-swap — the step the former host writer, which removed the
 * directory in the task worktree with {@code git rm -r}, reached only after the worktree's {@code
 * index.lock}, a lock with no compare-and-swap behind it. {@link #clearPending} stays the
 * container's: its host twin is {@link TerminalWriteMarker}.
 *
 * <p>Both are idempotent, each guarding on exactly what it edits: the receipt skips a registered
 * commit carrying no {@code task.json}, the cleanup skips a tip carrying no {@code .gnomish-task/}. A tip whose
 * envelope is already gone has nothing left to clear or remove, so the call changes nothing. That
 * is what lets a recovery run twice and equal running once. The receipt's guard has no host
 * counterpart, because {@link TerminalWriteMarker#clearPending} reads its envelope unguarded and
 * reports a missing one as a fault — a receipt runs only on a park, whose envelope is still present.
 *
 * <p>Crash consistency ({@code .claude/rules/crash-consistency.md}). Neither method is a transition
 * of its own: each is the tail step of one of the two terminal sequences the take flow orders, and
 * the outcome decides which of the two runs. A park goes outcome commit (intent), tracker write,
 * {@link #clearPending} (receipt). A completion goes outcome commit (intent), tracker write, {@link
 * #cleanUp} (the destructive last step) — removing the envelope takes the pending marker with it,
 * so a completion needs no separate receipt and never calls {@link #clearPending}. Each lands as a
 * single compare-and-swap commit, with the factory register, inside {@link
 * TaskLifecycleCommitWriter#build}, so the only kill window either opens is "before the commit":
 * the next pickup resolves the ref and reads the previous tip — a park whose marker is still set,
 * or a {@code Completed} tip still carrying its envelope. Both are named shapes of the {@code
 * task-branch-contract} capability, and their recovery owner is reconcile-on-resume, which rolls
 * forward by re-driving the step. The destructive {@link #cleanUp} runs only behind the confirmed
 * tracker finish, so no window ever removes the envelope a pickup would still need to classify the
 * branch.
 *
 * <p>Implements FR10 of harden-task-branch-contract; FR4, NFR-R1 of fix-terminal-receipt-convergence.
 */
final class GitObjectsTerminalCommits {

    private static final Logger log = LoggerFactory.getLogger(GitObjectsTerminalCommits.class);

    private GitObjectsTerminalCommits() {}

    /**
     * Rewrites the tip's {@code task.json} with the pending marker cleared, preserving every other
     * field verbatim by re-reading the raw DTO rather than rebuilding a domain outcome.
     *
     * <p>Kept in sync with {@link TerminalWriteMarker#clearPending}: both read the DTO they
     * rewrite from the registered commit, clear exactly the {@code trackerWritePending} field and preserve every
     * other envelope field verbatim, so a park reconciled in one mode reads as settled in the
     * other — and both name the write {@link TaskLifecycleEvent#WRITE_CONFIRMED}: its read, its
     * failure, its commit's subject and the anchor line's word (design D6 of
     * fix-untruthful-operator-reports); and in both the write stands on the reading it began with
     * (design D7 of fix-torn-pair-read): the envelope is read at the registered commit of the one
     * reading the caller took, and the confirming commit lands only while both refs still hold that
     * reading.
     *
     * @param gitObjects the bare-object facade the registered commit is read through
     * @param writer the lifecycle commit builder bound to this write's timestamp and identity
     * @param taskId the task whose marker is cleared; for error reporting
     * @param closing the pair the receipt lands on, its range judged; the envelope it rewrites is
     *     the registered commit's (design D26 of harden-verification-integrity)
     */
    static void clearPending(
            GitObjects gitObjects, TaskLifecycleCommitWriter writer, String taskId, LifecycleRange.Closing closing) {
        ObjectId registered = closing.registered();
        if (!gitObjects.exists(registered, EnvelopePaths.TASK_JSON_PATH)) {
            log.debug("pending-marker clear for task {} is a no-op: the registered commit carries no envelope", taskId);
            return;
        }
        TaskLifecycleEvent event = TaskLifecycleEvent.WRITE_CONFIRMED;
        TaskJsonDto cleared =
                writer.readCommitted(taskId, registered, event).dto().withTrackerWritePending(null);
        var _ = writer.commit(taskId, writer.putTaskJson(taskId, cleared, event), event, closing);
    }

    /**
     * The denials commit (design D16 of fix-egress-denial-channel), the sibling of {@link
     * #clearPending} and landed exactly as it is: the registered commit's {@code task.json} with
     * {@code denials} appended by identity ({@link InterruptedRoundDenials}), the commit on the
     * reading's tip, the register moving to it over the range {@code closing} judged. No other path
     * is edited, so the commit records no outcome and moves no position.
     *
     * <p>It names {@link TaskLifecycleEvent#INTERRUPTED_DENIALS}: its read, its failure, its
     * commit's subject and the anchor line's word (design D6 of fix-untruthful-operator-reports).
     * The event decides nothing — {@link TaskLifecycleCommitWriter#build} compares it with {@code
     * ABORTED} only.
     *
     * @param gitObjects the bare-object facade the registered commit is read through
     * @param writer the lifecycle commit builder bound to this write's timestamp and identity
     * @param taskId the task whose kept guard was read
     * @param closing the pair the commit lands on, its range judged
     * @param denials what the guard held that no record reports
     * @return whether the commit landed: not when the registered commit carries no envelope or the
     *     list already holds every entry
     */
    static boolean appendInterruptedDenials(
            GitObjects gitObjects,
            TaskLifecycleCommitWriter writer,
            String taskId,
            LifecycleRange.Closing closing,
            List<Denial> denials) {
        ObjectId registered = closing.registered();
        if (!gitObjects.exists(registered, EnvelopePaths.TASK_JSON_PATH)) {
            log.debug("denials commit for task {} is not written: the registered commit carries no envelope", taskId);
            return false;
        }
        TaskLifecycleEvent event = TaskLifecycleEvent.INTERRUPTED_DENIALS;
        Optional<TaskJsonDto> appended = InterruptedRoundDenials.appended(
                writer.readCommitted(taskId, registered, event).dto(), denials);
        if (appended.isEmpty()) {
            log.debug("denials commit for task {} is not written: the list already holds every entry", taskId);
            return false;
        }
        var _ = writer.commit(taskId, writer.putTaskJson(taskId, appended.get(), event), event, closing);
        return true;
    }

    /**
     * Removes {@code .gnomish-task/} from the tip in one commit, leaving every prior commit
     * reachable as the audit trail. The tip is tested for the directory, the thing this step
     * removes, rather than any single file inside it, so an already-cleaned branch is a no-op; the
     * FR2 anchor line of harden-logging-observability is logged by {@link LifecycleAnchor}, called from
     * {@link TaskLifecycleCommitWriter#build} after the commit lands, naming {@link
     * TaskLifecycleEvent#CLEANUP} by the word the commit's subject carries.
     *
     * @param gitObjects the bare-object facade the tip is read through
     * @param writer the lifecycle commit builder bound to this write's timestamp and identity
     * @param taskId the completed task; for error reporting
     * @param closing the pair the cleanup lands on, its range judged — on the host {@link
     *     JudgedRange#hostUndefended}
     */
    static void cleanUp(
            GitObjects gitObjects, TaskLifecycleCommitWriter writer, String taskId, LifecycleRange.Closing closing) {
        // The directory, not task.json: this step removes the directory, so the directory is what
        // "already cleaned" means.
        if (!gitObjects.exists(closing.tip(), EnvelopePaths.DIR_NAME)) {
            log.debug("cleanup commit for task {} is a no-op: the tip carries no envelope", taskId);
            return;
        }
        var _ = writer.commit(
                taskId, List.of(new TreeEdit.DeletePath(EnvelopePaths.DIR_NAME)), TaskLifecycleEvent.CLEANUP, closing);
    }
}
