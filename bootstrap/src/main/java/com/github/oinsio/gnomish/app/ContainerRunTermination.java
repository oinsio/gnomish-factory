package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.adapter.git.OriginReconciliation;
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer;
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore;
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepOwnership;
import com.github.oinsio.gnomish.app.serve.SandboxLifecyclePass;
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome;
import com.github.oinsio.gnomish.domain.engine.RunCommand;
import com.github.oinsio.gnomish.domain.engine.TaskOutcome;
import com.github.oinsio.gnomish.domain.engine.TrackerWrite;
import com.github.oinsio.gnomish.gitobjects.GitObjectsException;
import com.github.oinsio.gnomish.gitobjects.ObjectId;
import java.nio.file.Path;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The terminal-boundary operations of {@link ContainerRunSupport} (FR6, FR11, FR21, FR22, NFR-R2
 * of add-sandbox-core): the sweep, completion, park, abort and keep paths — every write that closes
 * a container run. Reading the branch back is the opposite direction and belongs to {@link
 * ContainerTipReader}.
 *
 * <p>An instance per run, built by {@link ContainerRunSupport} over the run's own collaborators:
 * the rounds whose box it disposes or stops, the lifecycle store whose push replicates each record
 * (FR1, FR6 of fix-lifecycle-push), and the tip reader its remote reconciliation reads from.
 *
 * <p>Every outcome is applied as the run's {@code End} (FR14 of model-task-run-aggregate).
 *
 * <p>Implements FR12 of fix-torn-pair-read.
 */
final class ContainerRunTermination {

    private static final Logger log = LoggerFactory.getLogger(ContainerRunTermination.class);

    /** What triggers the reconciliation of this class, for the log context. */
    private static final String TOUCHPOINT = "terminal-boundary";

    private final SandboxLifecyclePass sandboxLifecyclePass;
    private final ContainerRounds rounds;
    private final TaskLifecycleStore taskRepository;
    private final ContainerTipReader reader;
    private final OriginReconciliation origin;
    private final Path cloneDir;
    private final String taskId;

    ContainerRunTermination(
            SandboxLifecyclePass sandboxLifecyclePass,
            ContainerRounds rounds,
            TaskLifecycleStore taskRepository,
            ContainerTipReader reader,
            OriginReconciliation origin,
            Path cloneDir,
            String taskId) {
        this.sandboxLifecyclePass = sandboxLifecyclePass;
        this.rounds = rounds;
        this.taskRepository = taskRepository;
        this.reader = reader;
        this.origin = origin;
        this.cloneDir = cloneDir;
        this.taskId = taskId;
    }

    /**
     * Runs the startup sweep-lifecycle pass (FR6, FR7 of add-serve-sandbox-lifecycle): {@code run}
     * holds no claim and no tracker, so it passes no ownership verdict ({@link SweepOwnership#NONE},
     * FR12 of harden-verification-integrity) — tracked objects degrade to skipped-no-verdict (never
     * touched) while this run's own {@code mode=manual} objects are
     * governed by age alone. A missing Docker runtime — or any other failure of the pass — is
     * logged and swallowed here, never a failed run: the sweep is hygiene, not the task.
     */
    void sweepOrphans() {
        try {
            String summary = sandboxLifecyclePass.run(cloneDir, SweepOwnership.NONE);
            if (!summary.isBlank()) {
                log.info("gnomish run: {}", summary);
            }
        } catch (RuntimeException e) {
            log.info("gnomish run: sandbox lifecycle sweep skipped", e);
        }
    }

    /**
     * Completed terminal boundary (D19 ordering): dispose the round box first — the last in-box
     * commit was the state commit — then record the {@code Completed} outcome commit factory-side.
     * That commit is the completion's durable intent and nothing more: the cleanup commit is the
     * destructive last step and runs through {@code finishCleanup} once the terminal tracker write
     * has landed (FR10 of harden-task-branch-contract). The push that follows each commit is the
     * repository decorator's (FR1, FR6 of fix-lifecycle-push), not this boundary's.
     */
    void completeAndDispose(TaskOutcome.Completed completed) {
        rounds.dispose();
        // The completion's marker is owed on both paths: take's finish clears it on receipt, and a
        // manual run's cleanup commit removes it with the whole envelope at once.
        end(completed, TrackerWrite.OWED);
        reconcileRemote();
    }

    /**
     * The park's durable intent (FR10, design D12 of harden-task-branch-contract): the outcome
     * commit — carrying the pending marker when a tracker write is {@link TrackerWrite#OWED}, none
     * when a manual run owes {@link TrackerWrite#NONE} (design D8 of make-run-headless) — built
     * factory-side over bare objects and pushed by the repository decorator. The box is stopped by
     * the time this runs, so no in-box channel is involved — and by that change's FR17 this is the
     * last factory-side commit until the box is disposed.
     */
    void recordPark(TaskOutcome outcome, TrackerWrite trackerWrite) {
        end(outcome, trackerWrite);
    }

    /**
     * The terminal write's receipt (FR10 of harden-task-branch-contract): the cleared pending
     * marker, so a later resume reads the park as settled rather than orphaned.
     */
    void confirmTerminalWrite() {
        taskRepository.confirmTerminalWrite(taskId);
    }

    /**
     * The completion's destructive last step (FR10 of harden-task-branch-contract): the cleanup
     * commit stripping {@code .gnomish-task/} from the tip, run only once the tracker finish has
     * landed. No live box is required — the state commit was the last in-box commit (D15, D19).
     */
    void finishCleanup() {
        taskRepository.finishCleanup(taskId);
    }

    /**
     * Aborted terminal boundary (D19): the outcome commits on the last harvested tip, and the
     * repository decorator pushes it best-effort (FR1, FR6 of fix-lifecycle-push); the violating
     * box is kept as evidence — the caller's keep path stops it (see {@code
     * ContainerRunSupport.keepStopped}), volume and network retained. That keep path is also where
     * this boundary's remote reconciliation runs: every caller of this method follows it with
     * {@code keepStopped}, so the touchpoint sits there once rather than in each recording arm.
     */
    void recordAborted(TaskOutcome.Aborted outcome) {
        // An Aborted record never carries the pending marker whatever is stated here; OWED names
        // take's best-effort tracker write, the one external effect an abort still has.
        end(outcome, TrackerWrite.OWED);
    }

    /**
     * Records {@code outcome} as the {@link RunCommand.End} of the task run (design D17 of
     * model-task-run-aggregate): the run decides the last escalation and the mark, and its answer,
     * applied or already recorded, asks nothing more of this boundary.
     */
    private void end(TaskOutcome outcome, TrackerWrite trackerWrite) {
        taskRepository.apply(taskId, new RunCommand.End(RecordedOutcome.of(outcome), trackerWrite));
    }

    /**
     * The terminal-boundary touchpoint of a container run (FR3 of fix-lifecycle-push): the level
     * safety net behind the outcome's own recording push, delivering a tip an earlier round's
     * failed push left behind. The local tip comes from this mode's native reader, {@link
     * ContainerTipReader#localTip} (design D3), so no third tip-reading implementation appears; a
     * branch that vanished from under the run is nothing to reconcile.
     *
     * <p>A tip that could not be read skips the reconcile with a trace, as {@code
     * TaskBranchReconciliation} does on the host: the outcome is already recorded and pushed, so the
     * net behind it may not fail the run (FR12, design D11 of fix-torn-pair-read).
     */
    private void reconcileRemote() {
        String branch = TaskIdSanitizer.branchName(taskId);
        Optional<ObjectId> tip;
        try {
            tip = reader.localTip();
        } catch (GitObjectsException unread) {
            log.debug(
                    "origin reconciliation had no local tip to compare: taskId={}, branch={}, touchpoint={}",
                    taskId,
                    branch,
                    TOUCHPOINT,
                    unread);
            return;
        }
        tip.ifPresent(commit -> origin.reconcile(taskId, TOUCHPOINT, cloneDir, branch, commit.hex()));
    }

    /**
     * Keep semantics for a run that ended without disposing (a park, an abort, an EOF-interrupted
     * dialog): the container is stopped so no gnome process keeps executing, volume and network
     * remain for salvage and resume; a check's fresh box was disposed when its request ended.
     *
     * <p>This is the keep half of the terminal-boundary touchpoint (FR3 of fix-lifecycle-push);
     * {@link #completeAndDispose} covers the dispose half. For a park ({@code Escalated}/{@code
     * Paused}) it is the destructive last step of the sequence: the park's outcome commit ({@link
     * #recordPark}) and the recording push behind it precede the stop — constructive before
     * destructive, so a kill between the two leaves a parked branch and a running box, which the next
     * keep converges (design D8 of make-run-headless, "Crash consistency of the park"). The remote
     * reconciliation here is the level-based net behind that push: a park whose recording push was
     * lost, or an abort whose last round's push was, is delivered now.
     */
    void keepStopped() {
        rounds.stopKeeping();
        reconcileRemote();
    }
}
