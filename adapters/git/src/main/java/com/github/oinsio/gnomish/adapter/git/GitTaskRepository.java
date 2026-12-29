package com.github.oinsio.gnomish.adapter.git;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.github.oinsio.gnomish.adapter.git.FactoryRegisterRead.RegisterReading;
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonDto;
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper;
import com.github.oinsio.gnomish.adapter.git.state.TaskStateJson;
import com.github.oinsio.gnomish.app.port.TaskRepository;
import com.github.oinsio.gnomish.app.port.git.BasePin;
import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException;
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent;
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore;
import com.github.oinsio.gnomish.app.port.git.TaskRecord;
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource;
import com.github.oinsio.gnomish.app.project.RegisteredClone;
import com.github.oinsio.gnomish.atomicfile.AtomicFileWriter;
import com.github.oinsio.gnomish.domain.branch.EnvelopePaths;
import com.github.oinsio.gnomish.domain.engine.RunChange;
import com.github.oinsio.gnomish.domain.engine.RunCommand;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.gitobjects.GitObjects;
import com.github.oinsio.gnomish.gitobjects.ObjectId;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.io.IOException;
import java.nio.file.Path;
import java.time.InstantSource;
import java.util.List;
import java.util.Objects;

/**
 * The git realization of {@link TaskRepository} (design D1): creates the task branch and worktree
 * and writes the first {@code task.json} commit at start, and lands every later lifecycle event of
 * the run ({@link #apply}) as one worktree commit, the event decided by {@link LifecycleWrite}
 * (design D17 of model-task-run-aggregate).
 * Shares the branch with {@link GitAttemptPersistence}, split by file (D3): this class owns {@code
 * task.json} exclusively. Worktree setup is an internal concern (not on the port): every method
 * resolves the deterministic worktree via {@link TaskWorktreeManager#storeWorktree}, idempotent
 * for both fresh start and resume, over a local branch that must already exist — never created
 * there (design D10 of fix-terminal-receipt-convergence).
 *
 * <p>Strict port: any failure to durably record a lifecycle event is thrown as {@link
 * GitTaskRepositoryException}, but a reading the write begins with that was cut off, which leaves as
 * the bare refusal ({@link WriteReading}). The {@code Completed} envelope removal is {@link #finishCleanup},
 * the destructive last step of the completion sequence (FR15, design D4; FR10 of
 * harden-task-branch-contract); prior commits stay reachable as the audit trail (M4).
 *
 * <p>Both envelopes are written through the shared {@link AtomicFileWriter} (design D10 of
 * harden-task-branch-contract) — {@code task.json} here, {@code state.json} through {@link
 * StateFileWrite} — so no reader ever observes a partially written envelope.
 *
 * <p>The STARTED commit carries the initial {@code state.json} beside {@code task.json} (FR3,
 * design D2 of harden-task-branch-contract), so a run that dies before its first round completes
 * still leaves a readable branch — this class writes that one file and {@link
 * GitAttemptPersistence} owns every later write of it.
 *
 * <p>Kept in sync with {@link GitObjectsTaskRepository}: both media run the same task-lifecycle
 * write protocol, and in particular both take the task's start point as an already-peeled {@code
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
 * {@link ConsumedRequestRemoval} (an index removal staged after the envelope here, a tree edit there; FR14, design D7 of make-checkpoint-gate-durable), {@code
 * task.json} alone for an outcome, and no commit for an answer that lands nothing; and both stamp
 * the task file's {@code createdAt} from the injected {@link java.time.InstantSource}, never from a
 * clock of their own, so the two media cannot disagree on when a task started (FR20, design D14 of
 * supervise-daemon-loops-and-embed-dashboard); and in both a write stands on the reading it began with
 * (design D7 of fix-torn-pair-read): the pair is read once, before anything is read at the register,
 * both documents come from the registered commit that reading named, and the commit lands only while
 * both refs still hold the reading ({@link WorktreeClosingCommit} here, {@link PairCommitWrite} there).
 * A task's first commit differs by medium: here it lands under the reading taken after the branch was created,
 * and there the transaction expects both refs absent.
 *
 * <p>Implements FR1, FR2, FR3, FR5, FR15 of add-git-workflow; FR3, FR5, FR10 of
 * harden-task-branch-contract; FR9 of add-project-registry; FR10 of make-run-headless; FR3, FR7, FR14
 * of make-checkpoint-gate-durable; FR20 of supervise-daemon-loops-and-embed-dashboard; FR10 of
 * fix-egress-denial-channel; FR8, FR12 of fix-torn-pair-read.
 */
public final class GitTaskRepository implements TaskLifecycleStore {

    private final GitRunner runner;
    private final Path cloneDir;
    private final TaskBranchCreator branchCreator;
    private final TaskWorktreeManager worktreeManager;
    private final ClaimEpochSource epochs;
    private final InstantSource clock;
    private final GitObjects gitObjects;

    /**
     * @param runner the git subprocess runner
     * @param clone the registered clone (the {@code --dir} target) where branch/worktree ops run;
     *     per-task worktrees are materialized in its own worktree folder
     * @param epochs the tenure every lifecycle commit is stamped with (FR13 of
     *     harden-task-branch-contract); {@link ClaimEpochSource#NONE} where no claim is held
     * @param clock the source of the task file's {@code createdAt} (FR20 of
     *     supervise-daemon-loops-and-embed-dashboard); never null
     */
    public GitTaskRepository(GitRunner runner, RegisteredClone clone, ClaimEpochSource epochs, InstantSource clock) {
        this.runner = runner;
        this.cloneDir = clone.clonePath();
        this.branchCreator = new TaskBranchCreator(runner);
        this.worktreeManager = new TaskWorktreeManager(runner, clone);
        this.epochs = epochs;
        this.clock = clock;
        // The bare-object facade over the clone's own .git, its private indexes in the JVM temp
        // dir — the medium the cleanup commit is written through (design D8 of
        // fix-terminal-receipt-convergence), opened from the one clone this repository is bound
        // to, so it cannot name another; opening runs no git.
        this.gitObjects = GitObjects.open(
                cloneDir.resolve(".git"), Path.of(Objects.requireNonNull(System.getProperty("java.io.tmpdir"))));
    }

    /**
     * {@inheritDoc}
     *
     * @throws com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException if git refused the
     *     branch and could not say whether it exists, which is neither a taken nor a free branch name
     *     and no mistake in the task id or the base (FR12 of fix-torn-pair-read); also if the read of the
     *     pair the first commit stands on was cut off ({@link WriteReading})
     */
    @Override
    public void createTask(TaskContext context, ObjectId lawCommit, BasePin pin, TaskState initialState) {
        String taskId = context.taskId();
        BranchCreationResult result = branchCreator.createBranch(cloneDir, taskId, lawCommit);
        String baseCommit =
                switch (result) {
                    case BranchCreationResult.Created created -> created.baseCommit();
                    case BranchCreationResult.AlreadyExists already ->
                        throw new GitTaskRepositoryException(
                                taskId,
                                TaskLifecycleEvent.STARTED,
                                "creating branch",
                                UntrustedText.factory("branch \"" + already.branchName() + "\" already exists"));
                    case BranchCreationResult.BaseCommitMissing missing ->
                        throw new GitTaskRepositoryException(
                                taskId,
                                TaskLifecycleEvent.STARTED,
                                "creating branch",
                                UntrustedText.factory(
                                        "base commit \"" + missing.baseCommit() + "\" is not in this clone"));
                };

        RegisterReading reading = LifecycleRange.read(runner, cloneDir, taskId, TaskLifecycleEvent.STARTED);
        Path worktree = worktreeManager.storeWorktree(taskId);
        TaskJsonDto dto = TaskJsonMapper.birth(
                new TaskRecord(context, baseCommit, clock.instant(), null, null, false, pin, List.of()));
        StateFileWrite.write(worktree, taskId, initialState, TaskLifecycleEvent.STARTED);
        String json = serialize(taskId, dto, TaskLifecycleEvent.STARTED);
        writeAndCommit(taskId, worktree, json, TaskLifecycleEvent.STARTED, reading);
    }

    /**
     * Applies a lifecycle event in one worktree commit (FR14, design D17 of
     * model-task-run-aggregate): the run is read at the registered commit of the one pair reading the
     * commit then lands under (FR8, design D7 of fix-torn-pair-read), and decided by {@link
     * LifecycleWrite}, which holds the rule; this method keeps the medium's steps as the four old
     * writes run them. An event that clears an outcome stages {@code state.json} and {@code
     * task.json} and removes the consumed requests in the same commit; an outcome stages {@code
     * task.json} alone. A run that lands nothing makes no commit.
     */
    @Override
    public RunChange apply(String taskId, RunCommand command) {
        TaskLifecycleEvent event = LifecycleWrite.eventOf(command);
        RegisterReading reading = LifecycleRange.read(runner, cloneDir, taskId, event);
        RegisteredCommit registered = LifecycleRange.registeredOf(reading, taskId, event);
        Path worktree = restoredWorktree(taskId, registered, event);
        CommittedTaskJson committed = RequiredTaskJson.atRegisterOf(runner, worktree, registered, taskId, event);
        TaskState state = RequiredTaskState.atRegisterOf(runner, worktree, registered, taskId, event);
        LifecycleWrite write = LifecycleWrite.of(taskId, committed, state, command);
        return switch (write.decide()) {
            case LifecycleWrite.Decided.Keep keep -> keep.change();
            case LifecycleWrite.Decided.Land land -> {
                land(taskId, worktree, land, event, reading);
                write.logLanded(land.change());
                yield land.change();
            }
        };
    }

    private void land(
            String taskId,
            Path worktree,
            LifecycleWrite.Decided.Land land,
            TaskLifecycleEvent event,
            RegisterReading reading) {
        switch (land) {
            case LifecycleWrite.Decided.LandOutcome outcomeRecord ->
                writeAndCommit(taskId, worktree, outcomeRecord.taskDocument(), event, reading);
            case LifecycleWrite.Decided.LandState landState -> {
                StateFileWrite.write(worktree, taskId, landState.state(), event);
                writeAndCommitConsuming(taskId, worktree, landState.taskDocument(), event, reading);
            }
        }
    }

    /**
     * Commits the {@code Completed} cleanup commit — the destructive last step of the completion
     * sequence, run only behind the constructive receipts (FR10 of harden-task-branch-contract).
     * Removing {@code .gnomish-task/} takes the pending marker with it, so the cleaned tip needs no
     * separate receipt, and an already-cleaned tip is left alone.
     *
     * <p>The commit is written by the one writer both media share, {@link
     * GitObjectsTerminalCommits#cleanUp}, over bare objects in the clone's {@code .git} (design D8
     * of fix-terminal-receipt-convergence): no worktree, no index lock, and the branch moves with
     * its register in one compare-and-swap ref transaction, so two instances cleaning one task at
     * once are decided there — the loser finds the branch already moved. The task worktree is not
     * touched; the caller's disposal removes it behind this commit.
     *
     * @param taskId the completed task whose envelope is removed from the branch tip; never blank
     */
    @Override
    public void finishCleanup(String taskId) {
        // Host mode judges no range at the register's move (NG3, NG10; design D26 of
        // harden-verification-integrity): the pair is read once and its range left undefended by name.
        var reading = LifecycleRange.read(runner, cloneDir, taskId, TaskLifecycleEvent.CLEANUP);
        GitObjectsTerminalCommits.cleanUp(
                gitObjects,
                new TaskLifecycleCommitWriter(
                        gitObjects, TaskLifecycleCommitWriter.FACTORY_IDENTITY, clock.instant(), epochs),
                taskId,
                new LifecycleRange.Closing(reading, JudgedRange.hostUndefended(reading)));
    }

    /**
     * Clears the durable "tracker-write pending" marker for {@code taskId} once its terminal park's
     * tracker write has confirmed landed, committing the cleared {@code task.json} so a later
     * reconcile-on-resume reads the park as settled rather than orphaned (FR10, D10 of
     * add-claim-heartbeat). {@link TerminalWriteMarker} owns the envelope edit — it names the kill
     * windows and the recovery owner; this class owns worktree resolution and the confirming
     * commit, which names {@link TaskLifecycleEvent#WRITE_CONFIRMED}, as its bare-object twin does:
     * the event is the commit's subject, the failure's label and the anchor line's word (design D6
     * of fix-untruthful-operator-reports).
     *
     * @param taskId the task whose pending marker is cleared; never blank
     */
    @Override
    public void confirmTerminalWrite(String taskId) {
        TaskLifecycleEvent event = TaskLifecycleEvent.WRITE_CONFIRMED;
        RegisterReading reading = LifecycleRange.read(runner, cloneDir, taskId, event);
        RegisteredCommit registered = LifecycleRange.registeredOf(reading, taskId, event);
        Path worktree = restoredWorktree(taskId, registered, event);
        TerminalWriteMarker.clearPending(runner, worktree, registered, taskId);
        commitWith(taskId, worktree, event, reading);
    }

    /**
     * The task worktree with its factory-owned paths put back the way the registered commit has
     * them (design D18 of tighten-spec-contract): every write after STARTED stages the whole
     * worktree, so an envelope the gnome edited — committed above the register, or left in the
     * working tree — would otherwise ride the factory's own lifecycle commit; a violation's {@code
     * Aborted} outcome is built from the register's envelope this way, never the tip's.
     */
    private Path restoredWorktree(String taskId, RegisteredCommit registered, TaskLifecycleEvent event) {
        Path worktree = worktreeManager.storeWorktree(taskId);
        String step = "restoring the factory-owned paths";
        WriteReading.Refusal refusal = (_, unread) -> GitTaskRepositoryException.unread(taskId, event, step, unread);
        new EnvelopeRestore(runner, worktree).restore(registered, refusal).ifPresent(failure -> {
            throw new GitTaskRepositoryException(taskId, event, step, failure);
        });
        return worktree;
    }

    private static String serialize(String taskId, TaskJsonDto dto, TaskLifecycleEvent event) {
        try {
            return TaskStateJson.mapper().writeValueAsString(dto);
        } catch (JsonProcessingException e) {
            throw new GitTaskRepositoryException(taskId, event, "serializing task.json", e);
        }
    }

    private void writeAndCommit(
            String taskId, Path worktree, String json, TaskLifecycleEvent event, RegisterReading reading) {
        writeTaskJson(taskId, worktree, json, event);
        commitWith(taskId, worktree, event, reading);
    }

    /**
     * The commit of an event that clears an outcome (the two returns, the arbiter's decision, the
     * approval): the envelope is staged, then the consumed requests' removal is staged on top of it
     * ({@link ConsumedRequestRemoval}, FR14 of make-checkpoint-gate-durable), and one commit lands
     * both — the removal after {@link RoundStaging#stage}, so nothing under {@code decisions/} the worktree held
     * is re-added by the staging.
     */
    private void writeAndCommitConsuming(
            String taskId, Path worktree, String json, TaskLifecycleEvent event, RegisterReading reading) {
        writeTaskJson(taskId, worktree, json, event);
        stageAll(taskId, worktree, event);
        ConsumedRequestRemoval.stage(runner, worktree, taskId, event);
        commitStaged(taskId, worktree, event, reading);
    }

    private static void writeTaskJson(String taskId, Path worktree, String json, TaskLifecycleEvent event) {
        try {
            AtomicFileWriter.write(worktree.resolve(EnvelopePaths.TASK_JSON_PATH), json);
        } catch (IOException e) {
            throw new GitTaskRepositoryException(taskId, event, "writing task.json", e);
        }
    }

    /** Stages the worktree whole and commits it — every transition but those that clear an outcome. */
    private void commitWith(String taskId, Path worktree, TaskLifecycleEvent event, RegisterReading reading) {
        stageAll(taskId, worktree, event);
        commitStaged(taskId, worktree, event, reading);
    }

    private void stageAll(String taskId, Path worktree, TaskLifecycleEvent event) {
        new RoundStaging(runner, worktree).stage().ifPresent(refused -> {
            throw new GitTaskRepositoryException(
                    taskId, event, refused.command(), refused.result().stderr());
        });
    }

    /**
     * The host medium's task-lifecycle commit choke point for the transitions this class commits
     * itself — start, the outcome-clearing writes, outcome, terminal-write receipt — which is why the
     * FR2 anchor of harden-logging-observability ({@link LifecycleAnchor}, its one emitter) is called
     * here and not at each of those callers. The cleanup is written over bare objects, so its anchor
     * is called inside {@link TaskLifecycleCommitWriter#build} instead.
     *
     * <p>The commit lands with the factory register in one ref transaction ({@link
     * WorktreeClosingCommit}, design D13 of tighten-spec-contract), so every lifecycle commit is
     * registered the moment it is on the branch. The transaction holds both refs to {@code reading},
     * which the write began with, so a pair that moved since fails the write and lands nothing.
     *
     * <p>The anchor goes out after the commit succeeds: a failed commit has not put the transition
     * on the branch, and its own failure travels as the thrown {@link GitTaskRepositoryException}.
     *
     * <p>The message is the event's subject ({@link ServiceCommitMessages#subject}), never one
     * passed beside it: the event is the only name a lifecycle commit is given (design D6 of
     * fix-untruthful-operator-reports).
     */
    private void commitStaged(String taskId, Path worktree, TaskLifecycleEvent event, RegisterReading reading) {
        if (new WorktreeClosingCommit(runner)
                        .commit(
                                worktree,
                                taskId,
                                ClaimEpochTrailer.stamp(
                                        ServiceCommitMessages.subject(event),
                                        epochs.epochFor(taskId).orElse(null)),
                                reading,
                                JudgedRange.hostUndefended(reading))
                instanceof WorktreeClosingCommit.Outcome.Failed failed) {
            throw new GitTaskRepositoryException(taskId, event, failed.step(), failed.evidence());
        }
        LifecycleAnchor.written(taskId, event);
    }
}
