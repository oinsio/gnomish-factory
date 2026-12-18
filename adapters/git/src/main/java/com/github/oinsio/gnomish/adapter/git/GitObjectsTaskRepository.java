package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.adapter.git.state.StateJsonDto;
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
import com.github.oinsio.gnomish.domain.engine.Decision;
import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.domain.engine.Position;
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome;
import com.github.oinsio.gnomish.domain.engine.RunChange;
import com.github.oinsio.gnomish.domain.engine.RunCommand;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import com.github.oinsio.gnomish.domain.engine.TaskOutcome;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.domain.engine.TrackerWrite;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The sandboxed-mode realization of {@link TaskRepository} (design D19): the same five lifecycle
 * write points as {@link GitTaskRepository} — branch creation with {@code task.json}, the resume
 * decision, the terminal {@link TaskOutcome}, the receipt that clears its pending marker, and the
 * {@code Completed} cleanup — but created factory-side as plumbing commits over bare git objects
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
 * revised 2026-09-10); and both make no commit from {@link #recordOutcome} when the rewritten
 * {@code task.json} is byte for byte what the tip already carries, deciding that through {@link
 * CommittedTaskJson#carries} before any commit step (design D8 of make-run-headless, task 2.6);
 * the three outcome-clearing writes ({@code appendDecision}, {@code approveCheckpoint},
 * {@code resumeFrom}) land the same {@code task.json}/{@code state.json} fields in one commit and
 * refuse on the same tip conditions — the fields composed by {@link OutcomeClearingTaskJson}, the
 * refusals decided by {@link CheckpointApprovalCheck} and {@link ResumedWriteCheck} (design D6 of
 * make-checkpoint-gate-durable) — and remove the consumed requests under {@code decisions/} in that
 * same commit, the removal owned by {@link ConsumedRequestRemoval} (a tree edit here, an index
 * removal staged after the envelope there; FR14, design D7 of make-checkpoint-gate-durable); and
 * both stamp the task file's {@code createdAt} from the injected {@link java.time.InstantSource},
 * never from a clock of their own, so the two media cannot disagree on when a task started (FR20,
 * design D14 of supervise-daemon-loops-and-embed-dashboard); and both write decision records that
 * carry author, scope and supersedes identically, each entry composed by the one {@code task.json}
 * mapper through {@link OutcomeClearingTaskJson#withDecision}, so the two media cannot spell a
 * decision's scope or the record it supersedes differently (FR10, design D8 and D11 of
 * add-decision-arbiter); and neither carries a field of the tip's documents the domain does not
 * model into a rewrite, so the denial read position an earlier contract wrote disappears at the
 * next rewrite on both media alike (FR10 of fix-egress-denial-channel, design D10).
 *
 * <p>Strict port: any failure to durably record a lifecycle event is thrown as {@link
 * GitTaskRepositoryException}, matching {@link GitTaskRepository}. Implements FR25 of
 * add-sandbox-core; FR10 of make-run-headless; FR3, FR7, FR9, FR14 of make-checkpoint-gate-durable;
 * FR20 of supervise-daemon-loops-and-embed-dashboard; FR10 of fix-egress-denial-channel.
 */
public final class GitObjectsTaskRepository implements TaskLifecycleStore, InterruptedRoundDenialsWrite {

    private static final Logger log = LoggerFactory.getLogger(GitObjectsTaskRepository.class);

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

    @Override
    public void createTask(TaskContext context, ObjectId lawCommit, BasePin pin, TaskState initialState) {
        String taskId = context.taskId();
        String ref = TaskBranchRefs.head(taskId);
        if (gitObjects.resolveRef(ref).isPresent()) {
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
        TaskJsonDto dto = TaskJsonMapper.toDto(
                new TaskRecord(context, base.hex(), now, null, null, false, pin, List.of()), null, null, false);
        writer.create(
                taskId,
                base,
                writer.putTaskAndState(taskId, dto, initialState, TaskLifecycleEvent.STARTED),
                TaskLifecycleEvent.STARTED);
    }

    @Override
    public void appendDecision(String taskId, Decision decision, TaskState resetState) {
        var writer = writerFor();
        LifecycleRange.Closing closing = range.judged(taskId, TaskLifecycleEvent.RESUMED);
        ObjectId registered = closing.registered();
        // Appending the resume decision resets outcome to null in the same commit (FR5/D9 contract).
        TaskJsonDto dto = OutcomeClearingTaskJson.withDecision(
                writer.readCommitted(taskId, registered, TaskLifecycleEvent.RESUMED)
                        .dto(),
                decision);
        // One transition, one commit (FR4): the decision and its attempt-counter reset are two
        // tree edits of a single bare-object commit, never two tips.
        writer.commit(
                taskId,
                consuming(writer.putTaskAndState(taskId, dto, resetState, TaskLifecycleEvent.RESUMED)),
                TaskLifecycleEvent.RESUMED,
                closing);
    }

    /**
     * Opens the gate in one bare-object commit (FR3 of make-checkpoint-gate-durable), the twin of
     * {@link GitTaskRepository#approveCheckpoint}: refused on the tip's recorded position before any
     * object is built ({@link CheckpointApprovalCheck}), then {@code state.json} = {@code approved}
     * and the outcome-cleared {@code task.json} are two tree edits of one commit.
     */
    @Override
    public void approveCheckpoint(String taskId, Position.AwaitingApproval gate, TaskState approved) {
        TaskLifecycleEvent event = TaskLifecycleEvent.APPROVED;
        var writer = writerFor();
        LifecycleRange.Closing closing = range.judged(taskId, event);
        StateJsonDto tipState = writer.readCommittedState(taskId, closing.registered(), event);
        CheckpointApprovalCheck.requireAdmitted(
                taskId, gate, StateJsonMapper.fromDto(tipState).position(), approved);
        TaskJsonDto dto = OutcomeClearingTaskJson.of(
                writer.readCommitted(taskId, closing.registered(), event).dto());
        writer.commit(taskId, consuming(writer.putTaskAndState(taskId, dto, approved, event)), event, closing);
        CheckpointApprovalCheck.approved(taskId, gate, approved);
    }

    /**
     * Consumes the recorded outcome in one bare-object commit (FR7, design D4 of
     * make-checkpoint-gate-durable), the twin of {@link GitTaskRepository#resumeFrom}: refused on
     * the tip's {@code task.json} before any object is built ({@link ResumedWriteCheck}), then
     * {@code state.json} = {@code reset} and the outcome-cleared {@code task.json} are two tree edits of
     * one commit.
     */
    @Override
    public void resumeFrom(String taskId, TaskState reset) {
        TaskLifecycleEvent event = TaskLifecycleEvent.RESUMED;
        var writer = writerFor();
        LifecycleRange.Closing closing = range.judged(taskId, event);
        ObjectId registered = closing.registered();
        TaskJsonDto tipTask = writer.readCommitted(taskId, registered, event).dto();
        RecordedOutcome consumed = ResumedWriteCheck.requireRecordedOutcome(taskId, TaskJsonMapper.fromDto(tipTask));
        writer.commit(
                taskId,
                consuming(writer.putTaskAndState(taskId, OutcomeClearingTaskJson.of(tipTask), reset, event)),
                event,
                closing);
        ResumedWriteCheck.resumed(taskId, consumed, reset);
    }

    @Override
    public void recordOutcome(String taskId, TaskOutcome outcome, TrackerWrite trackerWrite) {
        TaskLifecycleEvent event = TaskOutcomeLifecycleEvent.of(outcome);
        var writer = writerFor();
        // An Aborted outcome closes a range that failed the judgement too, as a refused range
        // (design D26 of harden-verification-integrity): it takes nothing from it.
        LifecycleRange.Closing closing = range.ofOutcome(taskId, event);
        // Built from the registered envelope, never the tip's (design D18 of tighten-spec-contract),
        // as its host twin reads it; the commit still sits on the tip.
        CommittedTaskJson committed = writer.readCommitted(taskId, closing.registered(), event);
        TaskRecord current = TaskJsonMapper.fromDto(committed.dto());

        // A carried-over lastEscalation is display history (FR9 of make-checkpoint-gate-durable):
        // only the report this write records replaces it.
        EscalationReport recorded = outcome instanceof TaskOutcome.Escalated escalated ? escalated.report() : null;
        EscalationReport lastEscalation = recorded != null ? recorded : current.lastEscalation();
        // The durable "terminal write pending" marker, exactly as GitTaskRepository sets it (FR10,
        // D10 of add-claim-heartbeat; FR10 of harden-task-branch-contract): a terminal outcome whose
        // external effect is still owed carries it, and this commit is the durable intent the
        // tracker write follows. A record that owes no tracker write (a manual run's park, design
        // D8 of make-run-headless) sets no marker; Aborted's tracker write is best-effort and
        // carries none either way.
        boolean pending = trackerWrite == TrackerWrite.OWED && !(outcome instanceof TaskOutcome.Aborted);
        TaskJsonDto dto = TaskJsonMapper.toDto(current, outcome, lastEscalation, pending);
        String json = writer.serializeTaskJson(taskId, dto, event);
        // Idempotence (design D8 of make-run-headless; crash-consistency item 8), exactly as the host
        // twin decides it: a park re-recorded identically leaves the tip as it is.
        if (committed.carries(json)) {
            log.debug("outcome record for task {} is a no-op: the tip already carries it, event={}", taskId, event);
            return;
        }
        List<TreeEdit> edits = new ArrayList<>(writer.putTaskJson(json));
        if (outcome instanceof TaskOutcome.Aborted) {
            // The abort takes nothing from a refused range: state.json too is the registered one.
            edits.addAll(writer.registeredState(taskId, closing.registered(), event));
        }
        writer.commit(taskId, edits, event, closing);
    }

    /**
     * Applies a lifecycle event in one bare-object commit (FR14, design D17 of
     * model-task-run-aggregate), the twin of {@link GitTaskRepository#apply}: the run is read at
     * the registered commit of the one pair reading the commit's compare-and-swap then holds, and
     * decided by {@link LifecycleWrite}; this method keeps the medium's steps as the four old writes
     * run them. An outcome closes its range as {@link LifecycleRange#ofOutcome} does and lands
     * {@code task.json} alone, an abort with the registered {@code state.json} beside it; every
     * other event lands both documents and the removal of the consumed requests. A run that lands
     * nothing makes no commit.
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
        return switch (LifecycleWrite.decide(taskId, committed, state, command)) {
            case LifecycleWrite.Decided.Keep keep -> keep.change();
            case LifecycleWrite.Decided.Land land -> {
                writer.commit(taskId, edits(writer, taskId, registered, land), land.event(), closing);
                LifecycleWrite.landed(taskId, command, land);
                yield land.change();
            }
        };
    }

    private static List<TreeEdit> edits(
            TaskLifecycleCommitWriter writer, String taskId, ObjectId registered, LifecycleWrite.Decided.Land land) {
        TaskState written = land.state();
        if (written != null) {
            return consuming(writer.putTaskAndState(taskId, land.taskDocument(), written, land.event()));
        }
        List<TreeEdit> edits = new ArrayList<>(writer.putTaskJson(land.taskDocument()));
        if (land.event() == TaskLifecycleEvent.ABORTED) {
            // The abort takes nothing from a refused range: state.json too is the registered one.
            edits.addAll(writer.registeredState(taskId, registered, land.event()));
        }
        return edits;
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
