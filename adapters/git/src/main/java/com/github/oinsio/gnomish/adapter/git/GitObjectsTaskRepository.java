package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper;
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonDto;
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper;
import com.github.oinsio.gnomish.app.port.TaskRepository;
import com.github.oinsio.gnomish.app.port.git.BasePin;
import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException;
import com.github.oinsio.gnomish.app.port.git.InterruptedRoundDenialsWrite;
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent;
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore;
import com.github.oinsio.gnomish.app.port.git.TaskRecord;
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource;
import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.domain.engine.RunChange;
import com.github.oinsio.gnomish.domain.engine.RunCommand;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.gitobjects.CommitIdentity;
import com.github.oinsio.gnomish.gitobjects.GitObjects;
import com.github.oinsio.gnomish.gitobjects.ObjectId;
import com.github.oinsio.gnomish.gitobjects.StaleTipException;
import com.github.oinsio.gnomish.gitobjects.TreeEdit;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.file.Path;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;

/**
 * The sandboxed-mode realization of {@link TaskRepository} (design D19): the same lifecycle write
 * points as {@link GitTaskRepository} — branch creation with {@code task.json}, the lifecycle events
 * of the run ({@link #apply}, decided by {@link LifecycleWrite}), the receipt that clears the
 * pending marker, and the {@code Completed} cleanup — but created factory-side as plumbing commits over bare git objects
 * through {@link GitObjects}, with no working copy, no checkout, and no hook execution (FR17,
 * FR25). This is the write-side twin of the bare-object reads {@link BranchStateReader}/{@link
 * DeliveredBranchReader} already perform.
 *
 * <p>The in-box channel is unavailable exactly when these writes matter (D19): at creation no
 * environment exists yet, at abort the box is dead or quarantined, and at cleanup it is already
 * disposed. Each write therefore reads the current tip as a bare object, applies its edits over that
 * tip's tree, and advances the branch ref with git's atomic compare-and-swap — a tip moved by a
 * concurrent factory instance fails the write ({@link StaleTipException}) rather than being
 * force-overwritten, so no existing commit is ever lost. {@code task.json} never crosses the
 * environment channel, so it needs no harvest-time read-back (D16).
 *
 * <p>Ordering consequences of the bare-object approach (D19): an {@code Aborted} outcome commits on
 * the last harvested tip while the violating environment is left untouched as evidence, and the
 * {@code Completed} outcome and cleanup commits are created after the environment is disposed — the
 * last in-box commit was the state commit (D15), so no live environment is required here. Host mode
 * keeps {@link GitTaskRepository}'s worktree commits unchanged (G4, D20).
 *
 * <p>Crash consistency: every write point is one commit, so each kill window freezes a tip that is
 * a whole lifecycle state and never a half of one. The terminal sequence is constructive before
 * destructive — the outcome commit carries the "terminal write pending" intent, the tracker write
 * follows, {@link #confirmTerminalWrite} records its receipt, and only then does
 * {@link #finishCleanup} remove the envelope. A pickup that finds the marker still set re-drives
 * the tracker write; one that finds no envelope at all reads the task as finished, which is why
 * both tail commits are no-ops on a tip whose envelope has already gone
 * ({@link GitObjectsTerminalCommits}).
 *
 * <p>Kept in sync with {@link GitTaskRepository}: both media run the same task-lifecycle write
 * protocol, and in particular both take the task's start point as an already-peeled {@code
 * ObjectId} — the caller's single peel of its law binding — resolve no base <em>name</em> of their
 * own, verify the object is a commit this repository holds, and record that same commit as {@code
 * baseCommit} beside the {@code (ref, kind, rule)} pin (FR15, D12 of add-base-ref-resolution,
 * revised 2026-09-10); and both write every lifecycle event of an existing run through {@link
 * LifecycleWrite}, which reads the run at the registered commit, asks the task run what the event
 * changes and composes the {@code task.json} to land, so neither medium holds a rule of an event,
 * a refusal or the outcome record's idempotence of its own (design D17 of
 * model-task-run-aggregate); what stays mirrored is each medium's way of landing that answer: one
 * commit per event, with {@code task.json} and {@code state.json} and the removal of the consumed
 * requests under {@code decisions/} for the events that clear an outcome, the removal owned by
 * {@link ConsumedRequestRemoval} (a tree edit here, an index removal staged after the envelope there; FR14, design D7 of make-checkpoint-gate-durable), {@code
 * task.json} alone for an outcome, and no commit for an answer that lands nothing; and both stamp
 * the task file's {@code createdAt} from the injected {@link java.time.InstantSource}, never from a
 * clock of their own, so the two media cannot disagree on when a task started (FR20, design D14 of
 * supervise-daemon-loops-and-embed-dashboard); and in both a write stands on the reading it began with
 * (design D7 of fix-torn-pair-read): the pair is read once, before anything is read at the register,
 * both documents come from the registered commit that reading named, and the commit lands only while
 * both refs still hold the reading ({@link PairCommitWrite} here, {@link WorktreeClosingCommit} there).
 * A task's first commit differs by medium: here the transaction expects both refs absent, and there it lands
 * under the reading taken after the branch was created.
 *
 * <p>Strict port: any failure to durably record a lifecycle event is thrown as {@link
 * GitTaskRepositoryException}, matching {@link GitTaskRepository}, but a reading of the pair that was cut
 * off, which leaves as the bare refusal on both media ({@link WriteReading}). Implements FR25 of
 * add-sandbox-core; FR10 of make-run-headless; FR3, FR7, FR9, FR14 of make-checkpoint-gate-durable;
 * FR20 of supervise-daemon-loops-and-embed-dashboard; FR10 of fix-egress-denial-channel; FR12 of
 * fix-torn-pair-read.
 */
public final class GitObjectsTaskRepository implements TaskLifecycleStore, InterruptedRoundDenialsWrite {

    private final GitObjects gitObjects;
    private final CommitIdentity identity;
    private final InstantSource clock;
    private final ClaimEpochSource epochs;
    private final LifecycleRange range;

    /**
     * @param gitObjects the bare-object facade opened against the factory clone (git dir + a
     *     factory-private temp dir for indexes)
     * @param runner the git subprocess seam the pair is read and the range above the register judged
     *     through (design D26 of harden-verification-integrity)
     * @param cloneDir the same factory clone
     * @param epochs the tenure every lifecycle commit is stamped with (FR13 of
     *     harden-task-branch-contract); {@link ClaimEpochSource#NONE} where no claim is held
     * @param clock the source of commit timestamps and {@code createdAt} (FR20 of
     *     supervise-daemon-loops-and-embed-dashboard); never null
     */
    public GitObjectsTaskRepository(
            GitObjects gitObjects, GitRunner runner, Path cloneDir, InstantSource clock, ClaimEpochSource epochs) {
        this(gitObjects, runner, cloneDir, TaskLifecycleCommitWriter.FACTORY_IDENTITY, clock, epochs);
    }

    /**
     * @param gitObjects the bare-object facade opened against the factory clone
     * @param runner the git subprocess seam the pair is read and judged through
     * @param cloneDir the same factory clone
     * @param identity the name/email git records as author and committer of lifecycle commits
     * @param clock the source of commit timestamps and {@code createdAt} — injectable so specs pin
     *     deterministic commit ids (design D19)
     * @param epochs the tenure every lifecycle commit is stamped with (FR13)
     */
    public GitObjectsTaskRepository(
            GitObjects gitObjects,
            GitRunner runner,
            Path cloneDir,
            CommitIdentity identity,
            InstantSource clock,
            ClaimEpochSource epochs) {
        this.gitObjects = gitObjects;
        this.identity = identity;
        this.clock = clock;
        this.epochs = epochs;
        this.range = new LifecycleRange(runner, cloneDir);
    }

    /**
     * {@inheritDoc}
     *
     * @throws com.github.oinsio.gnomish.gitobjects.GitObjectsException if the clone's refs could not
     *     be read, which is neither a taken nor a free branch name and no mistake in the task id or
     *     the base (FR12 of fix-torn-pair-read)
     */
    @Override
    public void createTask(TaskContext context, ObjectId lawCommit, BasePin pin, TaskState initialState) {
        String taskId = context.taskId();
        String ref = TaskBranchRefs.head(taskId);
        if (gitObjects.ref(ref).isPresent()) {
            throw new GitTaskRepositoryException(
                    taskId,
                    TaskLifecycleEvent.STARTED,
                    "creating branch",
                    UntrustedText.factory("branch \"" + ref + "\" already exists"));
        }
        // The start point is already an object name (FR15, D12 revised 2026-09-10): this asks only
        // whether the clone holds it, never what a base name would resolve to here.
        ObjectId base = gitObjects
                .resolveRef(lawCommit.hex())
                .orElseThrow(() -> new GitTaskRepositoryException(
                        taskId,
                        TaskLifecycleEvent.STARTED,
                        "creating branch",
                        UntrustedText.factory("base commit \"" + lawCommit.hex() + "\" is not in this clone")));

        Instant now = clock.instant();
        var writer = new TaskLifecycleCommitWriter(gitObjects, identity, now, epochs);
        TaskJsonDto dto =
                TaskJsonMapper.birth(new TaskRecord(context, base.hex(), now, null, null, false, pin, List.of()));
        var _ = writer.create(
                taskId,
                base,
                writer.putTaskAndState(taskId, dto, initialState, TaskLifecycleEvent.STARTED),
                TaskLifecycleEvent.STARTED);
    }

    /**
     * Applies a lifecycle event in one bare-object commit (FR14, design D17 of
     * model-task-run-aggregate), the twin of {@link GitTaskRepository#apply}: the run is read at
     * the registered commit of the one pair reading the commit's compare-and-swap then holds, and
     * decided by {@link LifecycleWrite}; this method keeps the medium's steps as the four old writes
     * run them. The commit's event is the one {@link LifecycleWrite#eventOf} gives before the read.
     * An outcome closes its range through {@link LifecycleRange#ofOutcome}, where an abort may close
     * a range that failed, taking nothing from it, and lands {@code task.json} alone, an abort with
     * the registered {@code state.json} beside it; every other event lands both documents and the
     * removal of the consumed requests. A run that lands nothing makes no commit.
     */
    @Override
    public RunChange apply(String taskId, RunCommand command) {
        TaskLifecycleEvent event = LifecycleWrite.eventOf(command);
        var writer = writerFor();
        boolean outcome = command instanceof RunCommand.End;
        LifecycleRange.Closing closing = outcome ? range.ofOutcome(taskId, event) : range.judged(taskId, event);
        ObjectId registered = closing.registered();
        CommittedTaskJson committed = writer.readCommitted(taskId, registered, event);
        TaskState state = StateJsonMapper.fromDto(writer.readCommittedState(taskId, registered, event));
        LifecycleWrite write = LifecycleWrite.of(taskId, committed, state, command);
        return switch (write.decide()) {
            case LifecycleWrite.Decided.Keep keep -> keep.change();
            case LifecycleWrite.Decided.Land land -> {
                var _ = writer.commit(taskId, edits(writer, taskId, registered, land, event), event, closing);
                write.logLanded(land.change());
                yield land.change();
            }
        };
    }

    private static List<TreeEdit> edits(
            TaskLifecycleCommitWriter writer,
            String taskId,
            ObjectId registered,
            LifecycleWrite.Decided.Land land,
            TaskLifecycleEvent event) {
        return switch (land) {
            case LifecycleWrite.Decided.LandState landState ->
                consuming(writer.putTaskAndState(taskId, landState.taskDocument(), landState.state(), event));
            case LifecycleWrite.Decided.LandOutcome outcomeRecord -> {
                List<TreeEdit> edits = new ArrayList<>(writer.putTaskJson(outcomeRecord.taskDocument()));
                if (event == TaskLifecycleEvent.ABORTED) {
                    // The abort's commit carries the registered state.json, whatever a refused range
                    // above it changed (design D26 of harden-verification-integrity).
                    edits.addAll(writer.registeredState(taskId, registered, event));
                }
                yield edits;
            }
        };
    }

    /**
     * Clears the durable "terminal write pending" marker once the outcome's tracker write has
     * confirmed (FR10 of harden-task-branch-contract) — the receipt a later pickup reads instead of
     * re-driving the transition. The bare-object twin of {@link
     * GitTaskRepository#confirmTerminalWrite}: same marker, same meaning, built factory-side with no
     * environment involved, so a container park settles exactly as a host park does.
     *
     * @param taskId the task whose pending marker is cleared; never blank
     */
    @Override
    public void confirmTerminalWrite(String taskId) {
        GitObjectsTerminalCommits.clearPending(
                gitObjects, writerFor(), taskId, range.judged(taskId, TaskLifecycleEvent.WRITE_CONFIRMED));
    }

    /**
     * The denials commit (design D16 of fix-egress-denial-channel), the container's alone: built
     * beside the receipt ({@link GitObjectsTerminalCommits#appendInterruptedDenials}) and landed as
     * it is. An empty offer reads no pair.
     */
    @Override
    public boolean append(String taskId, List<Denial> denials) {
        if (denials.isEmpty()) {
            return false;
        }
        return GitObjectsTerminalCommits.appendInterruptedDenials(
                gitObjects, writerFor(), taskId, range.judged(taskId, TaskLifecycleEvent.INTERRUPTED_DENIALS), denials);
    }

    /**
     * The {@code Completed} cleanup commit — the destructive last step of the completion sequence,
     * run only behind the confirmed tracker finish (FR10 of harden-task-branch-contract). It removes
     * {@code .gnomish-task/} from the tip; prior commits stay reachable as the audit trail (FR15,
     * M4). No live environment is required: the state commit was the last in-box commit (D15, D19),
     * so the box may already be disposed.
     *
     * @param taskId the completed task whose envelope is removed from the branch tip; never blank
     */
    @Override
    public void finishCleanup(String taskId) {
        GitObjectsTerminalCommits.cleanUp(
                gitObjects, writerFor(), taskId, range.judged(taskId, TaskLifecycleEvent.CLEANUP));
    }

    /**
     * The edits of an outcome-clearing write: its envelope edits, then the removal of the requests
     * it consumes ({@link ConsumedRequestRemoval}, FR14 of make-checkpoint-gate-durable) — one tree,
     * one commit, so no tip shows the outcome cleared with the request still beside it.
     */
    private static List<TreeEdit> consuming(List<TreeEdit> envelope) {
        List<TreeEdit> edits = new ArrayList<>(envelope);
        edits.add(ConsumedRequestRemoval.treeEdit());
        return List.copyOf(edits);
    }

    private TaskLifecycleCommitWriter writerFor() {
        return new TaskLifecycleCommitWriter(gitObjects, identity, clock.instant(), epochs);
    }
}
