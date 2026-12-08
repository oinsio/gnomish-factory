package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.adapter.git.state.MalformedStateFileException;
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonDto;
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper;
import com.github.oinsio.gnomish.domain.branch.EnvelopePaths;
import com.github.oinsio.gnomish.domain.engine.Decision;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.file.Path;
import java.util.List;

/**
 * The task base read (design D8 of harden-verification-integrity, the single-owner row "Task base
 * read"; D2 as amended 2026-12-04): the commit the task branch was created from, as {@code task.json}
 * records it at a registered commit's envelope revision ({@link FactoryRegisterRead#envelopeRevision}),
 * read through the task-json reader and refused unless it is a full object id. It is the identity
 * the factory recorded at creation — never a {@code merge-base}, which recomputes and moves after a
 * squash merge — and it becomes a revision argument, so a value that is not an object id is never
 * handed to git.
 *
 * <p>Three callers: the usage walk ({@link TaskHistory}), which also reads {@code state.json} at the
 * same envelope revision through {@link #readEnvelope}, the attempt range ({@link
 * GitAttemptChanges}), and the decision-commit walk ({@link DecisionCommitWalk}), which takes the
 * decisions recorded at the same revision through {@link #decisions}. This file is the one production reader of {@code baseCommit()} for a range.
 *
 * <p>A class, not a record: its factory carries the decisions, and PIT cannot redefine a record's
 * methods reliably (hcoles/pitest#1285).
 *
 * <p>Implements FR19 of define-executor-contract; FR3, FR4, NFR-R2 of harden-verification-integrity.
 */
final class TaskBase {

    private final GitShowTip reader;
    private final RegisteredCommit envelope;
    private final TaskJsonDto task;

    private TaskBase(GitShowTip reader, RegisteredCommit envelope, TaskJsonDto task) {
        this.reader = reader;
        this.envelope = envelope;
        this.task = task;
    }

    /**
     * Reads the base of the task whose record {@code registered} carries.
     *
     * @throws BranchStateFileMissingException when the envelope revision carries no {@code task.json}
     * @throws MalformedStateFileException when its {@code baseCommit} is not a full object id, or the
     *     file cannot be read
     */
    static TaskBase read(GitRunner runner, Path cloneDir, RegisteredCommit registered) {
        RegisteredCommit envelope = new FactoryRegisterRead(runner).envelopeRevision(cloneDir, registered);
        GitShowTip reader = new GitShowTip(runner, cloneDir, envelope);
        TaskJsonDto task = TaskJsonMapper.readDto(readAt(reader, envelope, EnvelopePaths.TASK_JSON_PATH));
        if (!VerifiedTip.isObjectId(task.baseCommit())) {
            throw new MalformedStateFileException(EnvelopePaths.TASK_FILE, "baseCommit is not a full object id");
        }
        return new TaskBase(reader, envelope, task);
    }

    /** The task base: a full object id. */
    String commit() {
        return task.baseCommit();
    }

    /** The decisions {@code task.json} records at the envelope revision, in their recorded order. */
    List<Decision> decisions() {
        return TaskJsonMapper.fromDto(task).context().decisions();
    }

    /** The task id {@code task.json} records. */
    String taskId() {
        return task.taskId();
    }

    /**
     * Another envelope file at the same revision the base was read at.
     *
     * @throws BranchStateFileMissingException when the revision carries no {@code path}
     */
    UntrustedText readEnvelope(String path) {
        return readAt(reader, envelope, path);
    }

    private static UntrustedText readAt(GitShowTip reader, RegisteredCommit envelope, String path) {
        return reader.readAtRegister(path)
                .orElseThrow(() -> new BranchStateFileMissingException(
                        envelope.id(), path, UntrustedText.factory("the envelope revision carries no " + path)));
    }
}
