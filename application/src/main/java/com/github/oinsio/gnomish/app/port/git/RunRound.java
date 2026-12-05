package com.github.oinsio.gnomish.app.port.git;

import java.nio.file.Path;
import org.jspecify.annotations.Nullable;

/**
 * The round identity of one git-mode host run (design D22 of migrate-verify-to-executor-contract,
 * "The run's round cell has one owner"): the run's one {@link CurrentRound}, and the interrupted
 * verification the resume found, if any. The run preparation constructs it once, before the two
 * readers of the cell are built — the round source the host-git decoration opens rounds in
 * ({@link HostGitRounds}), and the attempt persistence whose range base it is ({@link
 * TaskStoreGit#attemptPersistence}) — so the snapshot, the persistence and the resume act on one
 * round identity (crash-consistency item 14). Nothing attaches a cell after construction.
 *
 * <p>The pending verification reaches the preparation as an argument from the path that asked the
 * no-salvage owner, never by a second read of the register inside the preparation — the shape of the
 * container's {@code ContainerRunSupport}, the container's per-run owner.
 *
 * <p>It names the clone the cell's commits live in, so the run's assembly can build the run's one
 * {@link AttemptChangesSource} over the cell from the medium's {@link AttemptClone} (design D2 as
 * amended 2026-12-04 of harden-verification-integrity); the clone is a location, never a commit, so
 * no base reaches the assembly this way.
 *
 * <p>Implements FR19 of migrate-verify-to-executor-contract; FR3, FR4 of harden-verification-integrity.
 *
 * @param clonePath the task's clone — not its linked worktree — whose object store holds the round's
 *     snapshot commits; never null
 * @param rounds the run's round cell; never null
 * @param pending the interrupted verification a resume continues, or {@code null} on a fresh run and
 *     on a resume that starts from a closed round
 */
public record RunRound(
        Path clonePath, CurrentRound rounds, @Nullable PendingVerification pending) {

    /**
     * A new run's round identity: a fresh cell beside {@code pending}, over {@code clone}.
     *
     * @param clone the task's clone; never null
     * @param pending the interrupted verification the resume found, or {@code null}
     * @return the run's round identity; never null
     */
    public static RunRound of(Path clone, @Nullable PendingVerification pending) {
        return new RunRound(clone, new CurrentRound(), pending);
    }
}
