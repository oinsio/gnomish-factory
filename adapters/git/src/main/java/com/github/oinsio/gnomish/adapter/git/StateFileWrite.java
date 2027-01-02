package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper;
import com.github.oinsio.gnomish.adapter.git.state.TaskStateJson;
import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException;
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent;
import com.github.oinsio.gnomish.atomicfile.AtomicFileWriter;
import com.github.oinsio.gnomish.domain.branch.EnvelopePaths;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import java.io.IOException;
import java.nio.file.Path;

/**
 * The lifecycle store's writes of {@code state.json} (FR3, FR4 of harden-task-branch-contract):
 * the synthesized initial state at STARTED, the attempt-counter reset a decision implies at
 * RESUMED, and the state past a gate at APPROVED (FR3 of make-checkpoint-gate-durable). Every other write of that file is {@link GitAttemptPersistence}'s — the one-writer rule
 * of the state directory holds, with this narrow lifecycle exception named here.
 *
 * <p>The file is written but not committed: the staging of the lifecycle commit ({@link RoundStaging}) that
 * follows picks it up, which is what makes the two envelopes one transition rather than two. The
 * write itself goes through the shared {@link AtomicFileWriter}, so a kill mid-write leaves the
 * complete previous content behind — but that atomicity covers this one file, not the transition.
 *
 * <p>The transition's durability point is the lifecycle commit (and its push), per the per-medium
 * table of {@code docs/adr/0003-crash-consistency.md}. The kill window between this write and that
 * commit therefore freezes an uncommitted worktree file over an unchanged branch tip, and the next
 * pickup classifies that tip — which still carries the shape it had before the transition began.
 * The two windows differ, so neither claim covers both:
 *
 * <ul>
 *   <li><b>RESUMED</b> and <b>APPROVED</b> — the tip still carries the previous envelope pair, so the pickup resumes
 *       and re-drives the same lifecycle write. The state written here is synthesized from the same
 *       inputs the re-drive uses, so the orphan and the re-driven file carry the same value:
 *       recovery is a plain roll-forward and running it twice equals running it once.
 *   <li><b>STARTED</b> — the tip carries no envelope at all, which classifies as {@code
 *       BranchShape.Bare} and routes to a fresh claim. In a clone that never saw the branch (it was
 *       never pushed) that starts the task over; in this same clone the local branch is still there
 *       and {@link TaskBranchCreator} answers {@code AlreadyExists}, so the take fails rather than
 *       committing the orphan.
 * </ul>
 *
 * <p>Either way the orphan does not reach a commit by itself, and since FR2 of fix-envelope-medium
 * it is read by nobody: the resume path ({@code TaskStoreGit#readRecordedState}) resolves at the registered commit, this
 * write takes no field from the file it replaces (FR10 of fix-egress-denial-channel), and salvage restores factory-owned
 * paths from it rather than from a dirty worktree (FR5).
 *
 * <p>Split out of {@link GitTaskRepository}, which keeps {@code task.json}: the two envelopes have
 * different writers and different rules, so the split moves a responsibility rather than only
 * line count.
 *
 * <p>Implements FR3, FR4, FR5 of harden-task-branch-contract; FR2 of fix-envelope-medium; FR10 of
 * fix-egress-denial-channel.
 */
final class StateFileWrite {

    private StateFileWrite() {}

    /**
     * Writes {@code state} as {@code .gnomish-task/state.json} in {@code worktree}, rendered from
     * {@code state} alone: nothing is carried from the file being rewritten or from the register,
     * so a read position an earlier contract wrote there disappears at this rewrite (FR10 of
     * fix-egress-denial-channel, design D10).
     *
     * @param worktree the task worktree holding the state directory
     * @param taskId the task whose state is written; for error reporting
     * @param state the state to record
     * @param event the lifecycle event this write belongs to; for error reporting
     */
    static void write(Path worktree, String taskId, TaskState state, TaskLifecycleEvent event) {
        Path target = worktree.resolve(EnvelopePaths.STATE_JSON_PATH);
        try {
            AtomicFileWriter.write(target, TaskStateJson.mapper().writeValueAsString(StateJsonMapper.toDto(state)));
        } catch (IOException e) {
            throw new GitTaskRepositoryException(taskId, event, "writing state.json", e);
        }
    }
}
