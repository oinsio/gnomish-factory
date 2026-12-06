package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.git.TaskIdSanitizer;
import com.github.oinsio.gnomish.app.port.git.CurrentRound;
import com.github.oinsio.gnomish.domain.engine.RoundToken;
import com.github.oinsio.gnomish.sandbox.EnvironmentLaw;
import com.github.oinsio.gnomish.sandbox.LiveBox;
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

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
 * <p>A box is sealed with the run's law right after it is materialized, so once per box (design D8 as
 * amended 2026-12-04 of harden-verification-integrity): the law is an argument of each call that may
 * create a box, never a field, so no box is created by a caller that does not hold the run's law.
 *
 * <p>Implements FR1, FR8, FR11 of harden-verification-integrity.
 */
public final class RoundBox implements RoundBoxView, RoundBoxStop {

    private final LiveBox<RoundToken> box;
    private final String branch;
    private final GitRunner runner;
    private final Path cloneDir;
    private final String taskId;
    private final CurrentRound rounds;

    // The box this live box last stopped; environments keep Object's equality, so a box created for a
    // later key is never it. Written by the round's thread at its close and read by the run's at a
    // revocation, so volatile.
    private volatile @Nullable TaskExecutionEnvironment stopped;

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
        this.branch = TaskIdSanitizer.branchName(taskId);
        this.box = new LiveBox<>(factory);
        this.runner = runner;
        this.cloneDir = cloneDir;
        this.taskId = taskId;
        this.rounds = rounds;
    }

    /**
     * The box of {@code round}: the recorded one while the key is unchanged, else one created for it
     * and sealed with {@code law} right after its materialize.
     *
     * @param law the run's law, sealed into a box this call creates; never null
     * @return the materialized, self-checked environment; never null
     */
    public TaskExecutionEnvironment forRound(RoundToken round, EnvironmentLaw law) {
        return box.environmentFor(round, (fresh, key) -> {
            fresh.materialize(branch, headFor(key));
            law.seal(fresh);
        });
    }

    /**
     * The task's first box, before any round: the box of the round about to open on the branch tip.
     *
     * @param law the run's law, sealed into the box if this call creates it; never null
     * @throws com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException if the tip
     *     cannot be resolved
     */
    public TaskExecutionEnvironment first(EnvironmentLaw law) {
        return forRound(RoundTokenMint.tip(runner, cloneDir, TaskBranchRefs.head(taskId)), law);
    }

    /** The recorded box, without waiting for a build in flight; empty before the first one. */
    @Override
    public Optional<TaskExecutionEnvironment> current() {
        return box.current();
    }

    /** The recorded box unless it was stopped (design D13 as amended of harden-verification-integrity). */
    @Override
    public Optional<TaskExecutionEnvironment> running() {
        return box.current().filter(recorded -> !Objects.equals(recorded, stopped));
    }

    /**
     * Stops the recorded box after its round's closing harvest and remembers it (design D13 as amended
     * of harden-verification-integrity): it is remembered first, so no write reaches it even when the
     * runtime refuses the stop; the next round's key disposes it, a park keeps it. No box recorded, no
     * stop.
     */
    @Override
    public void stop() {
        box.current().ifPresent(recorded -> {
            stopped = recorded;
            recorded.stop();
        });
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
