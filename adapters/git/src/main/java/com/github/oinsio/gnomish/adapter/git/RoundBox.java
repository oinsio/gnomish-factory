package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.git.TaskIdSanitizer;
import com.github.oinsio.gnomish.app.port.git.CurrentRound;
import com.github.oinsio.gnomish.domain.engine.RoundToken;
import com.github.oinsio.gnomish.sandbox.LiveBox;
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment;
import java.nio.file.Path;
import java.util.Optional;
import java.util.function.Function;

/**
 * The run's round box (design D11 of harden-verification-integrity; ADR 0021): the round role's
 * {@link LiveBox}, keyed by the {@link RoundToken} of the round it serves, so every round runs in
 * a box created for it and no box outlives its round's key. Held by the run's container support in
 * the place of the deleted segment lease, and asked by the round source for each round it opens or
 * continues.
 *
 * <p>Where a box is created is read from the record, never from a second source: the run's round
 * cell. A round the cell holds with registered commits — a round restored from its pending record
 * — gets a box at its last registered commit, the {@code HEAD} its executor's binding expects
 * ({@code executor/wire-contract}); any other round gets a box at the commit its token names, the
 * tip it opens on. The first box before the engine ({@link #first}) is keyed by the token the round
 * about to open will hold, read as the mint reads it ({@link RoundTokenMint#tip}); should the tip
 * move before that round opens, the live box replaces the box, which ran no round.
 *
 * <p>Implements FR8, FR11 of harden-verification-integrity.
 */
public final class RoundBox {

    private final LiveBox<RoundToken> box;
    private final GitRunner runner;
    private final Path cloneDir;
    private final String taskId;
    private final CurrentRound rounds;

    /**
     * @param factory builds a fresh, unmaterialized round box for the round a token names — its
     *     objects carry the token as their served label (design D14 as amended); never null
     * @param runner the git subprocess runner the first box's tip is read through; never null
     * @param cloneDir the factory clone the task branch lives in; never null
     * @param taskId the tracker's original task id; sanitized into the task branch name
     * @param rounds the run's round cell, the record a box's commit is read from; never null
     */
    public RoundBox(
            Function<RoundToken, ? extends TaskExecutionEnvironment> factory,
            GitRunner runner,
            Path cloneDir,
            String taskId,
            CurrentRound rounds) {
        String branch = TaskIdSanitizer.branchName(taskId);
        this.box = new LiveBox<>(factory, (fresh, round) -> fresh.materialize(branch, headFor(round)));
        this.runner = runner;
        this.cloneDir = cloneDir;
        this.taskId = taskId;
        this.rounds = rounds;
    }

    /**
     * The box of {@code round}: the recorded one while the key is unchanged, else one created for it.
     *
     * @return the materialized, self-checked environment; never null
     */
    public TaskExecutionEnvironment forRound(RoundToken round) {
        return box.environmentFor(round);
    }

    /**
     * The task's first box, before any round: the box of the round about to open on the branch tip.
     *
     * @throws com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException if the tip
     *     cannot be resolved
     */
    public TaskExecutionEnvironment first() {
        return forRound(RoundTokenMint.tip(runner, cloneDir, TaskBranchRefs.head(taskId)));
    }

    /** The recorded box, without waiting for a build in flight; empty before the first one. */
    public Optional<TaskExecutionEnvironment> current() {
        return box.current();
    }

    /**
     * The recorded box, for a collaborator that acts on the round in flight.
     *
     * @throws IllegalStateException if no round box exists yet
     */
    public TaskExecutionEnvironment requireCurrent() {
        return current().orElseThrow(() -> new IllegalStateException("no round box yet: no round has opened"));
    }

    /** Disposes the recorded box, if any; idempotent. */
    public void dispose() {
        box.dispose();
    }

    /** The commit {@code round}'s box is created at: its last registered commit, else its tip. */
    private String headFor(RoundToken round) {
        if (rounds.registeredChain().isEmpty() || !rounds.opened().equals(round)) {
            return round.commit();
        }
        return rounds.lastRegistered().orElseThrow();
    }
}
