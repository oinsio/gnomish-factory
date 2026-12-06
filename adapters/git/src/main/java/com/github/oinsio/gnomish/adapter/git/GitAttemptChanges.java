package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.adapter.git.state.MalformedStateFileException;
import com.github.oinsio.gnomish.app.port.git.AttemptChanges;
import com.github.oinsio.gnomish.app.port.git.AttemptChangesSource;
import com.github.oinsio.gnomish.app.port.git.AttemptClone;
import com.github.oinsio.gnomish.app.port.git.AttemptRange;
import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException;
import com.github.oinsio.gnomish.app.port.git.ClosedRound;
import com.github.oinsio.gnomish.app.port.git.CurrentRound;
import com.github.oinsio.gnomish.app.port.git.UnsupportedStateFileVersionException;
import com.github.oinsio.gnomish.domain.branch.EnvelopePaths;
import com.github.oinsio.gnomish.domain.verification.ChangeKind;
import com.github.oinsio.gnomish.domain.verification.ChangedPath;
import com.github.oinsio.gnomish.gitobjects.GitObjects;
import com.github.oinsio.gnomish.gitobjects.GitObjectsException;
import com.github.oinsio.gnomish.gitobjects.GitObjectsInterruptedException;
import com.github.oinsio.gnomish.gitobjects.ObjectId;
import com.github.oinsio.gnomish.gitobjects.TreeChange;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The git realization of {@link AttemptChangesSource} (design D2 as amended 2026-12-04 and D8 of
 * harden-verification-integrity): the attempt is the round cell's closed round's snapshot commit —
 * the read {@code RecordedAttemptCommitWorkspace} makes — the base is the one task base read ({@link
 * TaskBase}) at that commit, and what changed between them is the {@code gitobjects} change listing,
 * whose one production caller this is. The domain's {@link ChangeKind} is mapped from git's here.
 *
 * <p>A refused read is an answer, never a throw: a cell with no snapshot, an envelope that carries no
 * readable {@code task.json}, a base that is no object id, or a listing git refused each answers
 * {@link AttemptChanges.Unreadable}, so the reader fails its check as {@code infrastructure} rather
 * than reading an unknown list as an empty one. An interrupt is not an answer and propagates.
 *
 * <p>Implements FR3, FR4, NFR-R2 of harden-verification-integrity.
 */
public final class GitAttemptChanges implements AttemptChangesSource {

    private final GitRunner runner;
    private final Path clone;
    private final GitObjects objects;
    private final CurrentRound rounds;

    private GitAttemptChanges(GitRunner runner, Path clone, CurrentRound rounds) {
        this.runner = runner;
        this.clone = clone;
        // The bare-object facade over the clone's own .git, its private indexes in the JVM temp dir
        // (unused here: a listing builds no index); opening runs no git.
        this.objects = GitObjects.open(
                clone.resolve(".git"), Path.of(Objects.requireNonNull(System.getProperty("java.io.tmpdir"))));
        this.rounds = rounds;
    }

    /**
     * The clone at {@code clone}, read through {@code runner}, as the maker of a run's source.
     *
     * @param runner the git subprocess runner the task base is read through; never null
     * @param clone the clone (not a linked worktree) whose object store holds the attempt commits
     * @return the medium's clone; never null
     */
    public static AttemptClone in(GitRunner runner, Path clone) {
        return rounds -> new GitAttemptChanges(runner, clone, rounds);
    }

    @Override
    public AttemptChanges current() {
        Optional<ClosedRound> closed = rounds.snapshot();
        if (closed.isEmpty()) {
            return new AttemptChanges.Unreadable(
                    UntrustedText.factory("the round under verification has no attempt commit in the run's cell"));
        }
        String attempt = closed.get().attemptCommit();
        try {
            TaskBase base = TaskBase.read(runner, clone, FactoryRegisterRead.snapshotOf(closed.get()));
            var range = new AttemptRange(ObjectId.of(base.commit()), ObjectId.of(attempt));
            return listed(range, objects.listChanges(range.base(), range.attempt()));
        } catch (GitObjectsInterruptedException interrupted) {
            throw interrupted;
        } catch (BranchStateFileMissingException
                | MalformedStateFileException
                | UnsupportedStateFileVersionException
                | UncheckedIOException
                | BranchTipUnavailableException
                | GitObjectsException unread) {
            return new AttemptChanges.Unreadable(UntrustedText.subprocess(
                    "the attempt range at " + attempt + " cannot be read: " + String.valueOf(unread.getMessage())));
        }
    }

    private static AttemptChanges listed(AttemptRange range, List<TreeChange> changes) {
        List<ChangedPath> paths = new ArrayList<>();
        long lines = 0;
        for (TreeChange change : changes) {
            if (!change.path().startsWith(EnvelopePaths.DIR)) {
                paths.add(new ChangedPath(change.path(), kind(change.kind())));
                lines += change.added() + change.removed();
            }
        }
        return new AttemptChanges.Listed(range, paths, lines);
    }

    private static ChangeKind kind(TreeChange.Kind kind) {
        return switch (kind) {
            case ADDED -> ChangeKind.ADDED;
            case MODIFIED -> ChangeKind.MODIFIED;
            case DELETED -> ChangeKind.DELETED;
        };
    }
}
