package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.adapter.git.state.EgressCursorDto;
import com.github.oinsio.gnomish.adapter.git.state.TraceLineWriter;
import com.github.oinsio.gnomish.app.port.git.ClosedRound;
import com.github.oinsio.gnomish.app.port.git.CurrentRound;
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource;
import com.github.oinsio.gnomish.domain.branch.EnvelopePaths;
import com.github.oinsio.gnomish.domain.engine.AttemptKey;
import com.github.oinsio.gnomish.domain.engine.PendingSubject;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.domain.engine.ToolTrace;
import com.github.oinsio.gnomish.domain.engine.port.AttemptPersistence;
import com.github.oinsio.gnomish.gitobjects.GitObjects;
import com.github.oinsio.gnomish.gitobjects.ObjectId;
import com.github.oinsio.gnomish.gitobjects.TreeEdit;
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment;
import java.nio.file.Path;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The sandboxed realization of the engine's {@link AttemptPersistence} port (FR21, FR22, design
 * D15, D16): where host mode closes a round as one worktree commit ({@link GitAttemptPersistence}),
 * a sandboxed round closes in two steps — the executor's snapshot commit ({@link
 * EnvironmentRoundSnapshot}, already harvested by the time this port is called) and this class's
 * <b>state commit</b>, built from objects in the factory clone (design D19 of
 * harden-verification-integrity): {@code state.json} and the round trace become blobs, the tree is
 * the round's last registered commit's with those two paths replaced, that commit is the only parent,
 * and the branch and the register move to it in one ref transaction under a compare-and-swap ({@link
 * RegisteredCommitWrite}). The round box is stopped once its snapshot is harvested, so nothing is
 * written into it or fetched from it for this commit, and a process left there cannot reach it.
 *
 * <p>The snapshot is judged first ({@link SnapshotJudgement}: the admission, and its identity),
 * before anything is written — the persist is where the engine turns a boundary into {@code Aborted}.
 *
 * <p>The round being persisted is read whole from the run's {@link CurrentRound} cell (design D10
 * of make-checkpoint-gate-durable): its token names the carve-out, its registered commit the state
 * commit's parent. A persist with no closed round throws. The denial cursor {@code state.json}
 * carries is the recorded round box's read position; a resume of an interrupted verification records
 * no round box, and carries the registered commit's cursor forward ({@link EnvironmentRoundDocuments}).
 *
 * <p>{@link #persistPending} lands a check's pending commit from objects in the factory clone ({@link
 * HostPendingCommit}, the host's own implementation opened over the clone's {@code .git}), and a
 * round's own pending commit in its running box ({@link InBoxPendingCommit}; D21 of
 * migrate-verify-to-executor-contract), so the box's {@code HEAD} follows it.
 *
 * <p>Kept in sync with {@link GitAttemptPersistence}: both must close a round with the same durable
 * sequence — {@code state.json} and the round's trace written first, then one commit stamped with
 * the claim epoch carrying both — judge the gnome's range with the one {@link GnomeRangeInspection},
 * keep the factory-owned paths of the round commit the factory's own (here the tree is the registered
 * commit's with the two blobs replaced; there the worktree is restored from the register before
 * staging), land the round commit with its register in one ref transaction carried to origin by one
 * atomic push (design D13, D18 of tighten-spec-contract); and write the pending commit alike: exactly
 * {@code state.json}, its tree the registered commit's with that one blob replaced, its only parent
 * the registered commit (a check's entry from objects through the one {@link HostPendingCommit} on
 * both media; here a round's own entry through a private index in the box), its register in the same
 * transaction, its subject from {@link PendingWrite} (D21; D7, D11 of extract-agent-round-runner):
 * {@code gnomish: pending <stage>#<round> <token>} for either entry subject, a check's entry above
 * the round's {@code gnomish: snapshot}, the round's own (a pending round commit) above its {@code
 * gnomish: pending-snapshot} (here closed by the box's round close, there by the host trigger); and
 * settle the working copy's {@code state.json} lag right after a pending round commit lands, never
 * after a check's, through the one {@link PendingStateLag#afterLanding} (here the box's working copy,
 * there the worktree). The denial cursor and the round's decision carve-out are environment-side
 * only: the host has no denial source, and its request never enters the working copy.
 *
 * <p>Kill windows (crash-consistency rule; design D9 of harden-verification-integrity). The objects
 * of the state commit are written with no lock; its durable step is the ref transaction, the push
 * {@link PushBestEffortAttemptPersistence}'s. A kill before the transaction freezes "round not
 * closed": the register still names the round's last registered commit, and the next pickup
 * re-verifies from the attempt commit. A kill after it, before the push, freezes "closed locally, not
 * pushed", converged by the next push of this branch.
 *
 * <p>Implements FR21, FR22, FR23 of add-sandbox-core; FR13 of harden-logging-observability; FR13,
 * FR15 of make-checkpoint-gate-durable; FR13, NFR-S2 of tighten-spec-contract; FR10 of
 * extract-agent-round-runner; FR8 of harden-verification-integrity.
 */
public final class EnvironmentAttemptPersistence implements AttemptPersistence {

    private final RoundBoxView box;
    private final GitRunner runner;
    private final Path cloneDir;
    private final GitObjects gitObjects;
    private final CurrentRound rounds;
    private final ClaimEpochSource epochs;
    private final SnapshotJudgement snapshots;
    private final RegisteredCommitWrite stateCommit;
    private final HostPendingCommit checkPending;

    /**
     * @param box the run's round box: the denial position is read from it when one is recorded, and
     *     a round's own pending commit is made in it; never written for the state commit
     * @param runner the git subprocess runner for factory-side ref reads and the admission
     * @param cloneDir the factory clone the record is built in
     * @param gitObjects the bare-object facade opened against the factory clone
     * @param rounds the run's round cell; the closed round names the carve-out and the registered
     *     commit the state commit sits on
     * @param epochs the tenure the commits are stamped with (FR13 of harden-task-branch-contract);
     *     {@link ClaimEpochSource#NONE} where no claim is held
     * @param clock the time the factory-built commits carry
     */
    public EnvironmentAttemptPersistence(
            RoundBoxView box,
            GitRunner runner,
            Path cloneDir,
            GitObjects gitObjects,
            CurrentRound rounds,
            ClaimEpochSource epochs,
            InstantSource clock) {
        this.box = box;
        this.runner = runner;
        this.cloneDir = cloneDir;
        this.gitObjects = gitObjects;
        this.rounds = rounds;
        this.epochs = epochs;
        this.snapshots = new SnapshotJudgement(runner, cloneDir, gitObjects);
        this.stateCommit = new RegisteredCommitWrite(gitObjects, epochs, clock);
        this.checkPending = new HostPendingCommit(runner, cloneDir, epochs, clock);
    }

    @Override
    public void persist(String taskId, TaskState state, ToolTrace trace) {
        AttemptKey key = trace.key();
        // Throws when the cell holds no closed round: there is no fallback read of the tip (design
        // D10 of make-checkpoint-gate-durable, alternative C rejected).
        ClosedRound round = rounds.closed();

        // The token is the tip the round opened on: the name of the one permitted decision file,
        // one value recorded once (FR13, FR15); the subject is the one the step chose for it (D22).
        snapshots.judge(taskId, key, round, RoundSnapshot.subject(key, round.token(), round.close()));

        String registered = round.registered();
        String tracePath = EnvelopePaths.DIR + TraceLineWriter.relativePath(key);
        var edits = List.<TreeEdit>of(
                new TreeEdit.PutFile(
                        EnvelopePaths.STATE_JSON_PATH,
                        EnvironmentRoundDocuments.state(taskId, key, state, cursor(taskId, registered))),
                new TreeEdit.PutFile(tracePath, EnvironmentRoundDocuments.trace(trace)));
        try {
            stateCommit.land(taskId, ServiceCommitMessages.round(AttemptPersistence.roundOf(state)), registered, edits);
        } catch (RuntimeException e) {
            throw new GitPersistFailedException(taskId, key.stage(), key.attempt(), "state commit", e);
        }
    }

    /**
     * @throws GitPersistFailedException if the round has no snapshot, or a step failed
     * @throws RoundBoundaryViolationException if a round's harvested pending commit is not the
     *     factory's
     */
    @Override
    public void persistPending(String taskId, TaskState state) {
        PendingWrite write = PendingWrite.of(taskId, state);
        ClosedRound round = write.landsOn(rounds.snapshot());
        switch (write.last().subject()) {
            case PendingSubject.Check _ ->
                rounds.pendingRegistered(checkPending.land(write, state, round.registered()));
            case PendingSubject.Round _ -> {
                TaskExecutionEnvironment running = box.requireCurrent();
                rounds.pendingRegistered(new InBoxPendingCommit(running, runner, cloneDir, gitObjects, epochs)
                        .land(write, state, round));
                new PendingStateLag(WorkingCopyGit.inBox(running)).afterLanding(write, rounds.registeredChain());
            }
        }
    }

    /**
     * The cursor the state commit carries: the recorded round box's read position — its own answer,
     * none included — else, with no round box recorded, the registered commit's carried forward.
     */
    private @Nullable EgressCursorDto cursor(String taskId, String registered) {
        Optional<TaskExecutionEnvironment> recorded = box.current();
        if (recorded.isPresent()) {
            return recorded.get()
                    .denialCursor()
                    .map(c -> new EgressCursorDto(c.source(), c.position()))
                    .orElse(null);
        }
        // Read only: the writer builds nothing here.
        return new TaskLifecycleCommitWriter(
                        gitObjects, TaskLifecycleCommitWriter.FACTORY_IDENTITY, Instant.EPOCH, epochs)
                .tipStateCursor(taskId, ObjectId.of(registered));
    }
}
