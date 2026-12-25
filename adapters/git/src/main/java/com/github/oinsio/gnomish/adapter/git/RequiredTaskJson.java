package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException;
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent;
import com.github.oinsio.gnomish.domain.branch.EnvelopePaths;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.file.Path;

/**
 * The host medium's read of {@code task.json} for a transition that <em>requires</em> the envelope
 * to be there — the one owner of that read for both host-side rewrites: the lifecycle rewrites in
 * {@link GitTaskRepository} and the terminal-write receipt in {@link TerminalWriteMarker}.
 *
 * <p>The read resolves at the task's registered commit ({@link RegisterBase}), not at its working
 * copy (FR2, design D1 of fix-envelope-medium) and not at a {@code HEAD} the gnome may have
 * committed above the register (design D18 of tighten-spec-contract): the file on disk is where
 * the <em>next</em> envelope version is staged, and a violation's {@code Aborted} outcome must be
 * built from the factory's own record, never the tip's.
 *
 * <p>Unlike a classifier's read, a non-zero exit here is never read as absence: a revision with no
 * such path, an unborn {@code HEAD} and a corrupt object all end this way and only git can say
 * which, so the refusal carries git's own words as the exception's detail rather than leaving them
 * to a DEBUG line. Absence itself is still a fault on this path — every transition that rewrites
 * the envelope runs on a branch that carries one.
 *
 * <p>Implements FR2 of fix-envelope-medium; FR5 of harden-logging-observability; FR8 of
 * fix-torn-pair-read.
 */
final class RequiredTaskJson {

    private RequiredTaskJson() {}

    /**
     * @param runner the git subprocess runner the register read goes through
     * @param worktree the task worktree; the object store is the clone's
     * @param registered the commit the caller's reading of the pair named
     * @param taskId the task whose envelope is read; for error reporting
     * @param event the lifecycle write this read serves; for error reporting
     * @return the branch's current {@code task.json}: the committed text and its raw wire DTO
     * @throws GitTaskRepositoryException if the register read exits non-zero, carrying git's own
     *     diagnosis of why
     */
    static CommittedTaskJson atRegisterOf(
            GitRunner runner, Path worktree, RegisteredCommit registered, String taskId, TaskLifecycleEvent event) {
        return CommittedTaskJson.parse(
                documentAtRegister(runner, worktree, registered, taskId, event, EnvelopePaths.TASK_JSON_PATH));
    }

    /**
     * The required read itself, for either envelope file: {@link RequiredTaskState} reads {@code
     * state.json} through it under the same rule.
     *
     * @param path the envelope file to read at the registered commit
     * @return the file's content as committed, still a carrier
     * @throws GitTaskRepositoryException if the register read exits non-zero, carrying git's diagnosis
     */
    static UntrustedText documentAtRegister(
            GitRunner runner,
            Path worktree,
            RegisteredCommit registered,
            String taskId,
            TaskLifecycleEvent event,
            String path) {
        GitCommandResult result = RegisterBase.show(runner, worktree, registered, path);
        if (result.exitCode() != 0) {
            throw new GitTaskRepositoryException(
                    taskId,
                    event,
                    "reading " + path + " at the registered commit of " + worktree + ", git show exited "
                            + result.exitCode(),
                    result.stderr());
        }
        return result.stdout();
    }
}
