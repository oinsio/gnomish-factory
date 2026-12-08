package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.DoNotMutate;
import com.github.oinsio.gnomish.adapter.check.SandboxCheckEnvironmentSource;
import com.github.oinsio.gnomish.adapter.git.BestEffortClosingPush;
import com.github.oinsio.gnomish.adapter.git.EnvironmentAttemptPersistence;
import com.github.oinsio.gnomish.adapter.git.EnvironmentSalvage;
import com.github.oinsio.gnomish.adapter.git.GitAttemptChanges;
import com.github.oinsio.gnomish.adapter.git.GitInfrastructureRetry;
import com.github.oinsio.gnomish.adapter.git.GitObjectsTaskRepository;
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner;
import com.github.oinsio.gnomish.adapter.git.PushBestEffortAttemptPersistence;
import com.github.oinsio.gnomish.adapter.git.PushBestEffortTaskLifecycleStore;
import com.github.oinsio.gnomish.adapter.git.RemoteAttemptDelivery;
import com.github.oinsio.gnomish.adapter.git.RoundBox;
import com.github.oinsio.gnomish.adapter.git.SalvageImport;
import com.github.oinsio.gnomish.adapter.git.SandboxRoundEnvironmentSource;
import com.github.oinsio.gnomish.adapter.git.SnapshotTipCheck;
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer;
import com.github.oinsio.gnomish.app.port.TrackerWrite;
import com.github.oinsio.gnomish.app.port.git.CurrentRound;
import com.github.oinsio.gnomish.app.port.git.PendingVerification;
import com.github.oinsio.gnomish.app.port.git.RevocationLeftovers;
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore;
import com.github.oinsio.gnomish.app.port.git.TaskRecord;
import com.github.oinsio.gnomish.app.port.run.SandboxRunPieces;
import com.github.oinsio.gnomish.app.port.run.SandboxRunSupport;
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource;
import com.github.oinsio.gnomish.app.serve.SandboxLifecyclePass;
import com.github.oinsio.gnomish.app.workspace.RecordedAttemptCommitWorkspace;
import com.github.oinsio.gnomish.domain.engine.TaskOutcome;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.domain.engine.port.AttemptPersistence;
import com.github.oinsio.gnomish.domain.engine.time.TimeEquipment;
import com.github.oinsio.gnomish.gitobjects.GitObjects;
import com.github.oinsio.gnomish.sandbox.DenialCursor;
import com.github.oinsio.gnomish.sandbox.EnvironmentLaw;
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment;
import com.github.oinsio.gnomish.sandbox.environment.ContainerEnvironments;
import com.github.oinsio.gnomish.sandbox.environment.LeasedEnvironment;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The per-run bundle of container-mode collaborators (the integration pass of
 * add-sandbox-core): one place that assembles the run's round box — one box per
 * round, keyed by its token (design D11 of harden-verification-integrity) — the
 * round cell, the sandboxed persistence with
 * best-effort push, the factory-side lifecycle repository over bare git
 * objects (D19), salvage, and the {@link SandboxRunPieces} handed to {@link
 * RunAssembly#withSandbox}. Both the fresh container run and the
 * container resume build exactly one of these once the task branch exists.
 *
 * <p>The single realization of {@link SandboxRunSupport}: every adapter this class names —
 * Docker, the git subprocess, the bare-object reader — stops here, and the runners above it see
 * the port alone (task 4.4, D12 of split-into-modules).
 *
 * <p>Implements FR3, FR5, FR6, FR12, FR21, FR25 of add-sandbox-core; FR13 of
 * make-checkpoint-gate-durable; FR18, FR22 of supervise-daemon-loops-and-embed-dashboard.
 */
final class ContainerRunSupport implements SandboxRunSupport {

    final GitProcessRunner runner;
    final Path cloneDir;
    final String taskId;
    final String branch;
    final ContainerEnvironments environments;
    // The run's one round cell (design D10 of make-checkpoint-gate-durable): the round source
    // opens each round in it, the snapshot closes it, the run's assembly restores an interrupted
    // one; the persistence and the check workspace read the closed round from it.
    final CurrentRound rounds = new CurrentRound();
    // The round role's live box, keyed by the round's token, in the deleted segment lease's place
    // (design D11 of harden-verification-integrity); the round box reads where to create a box
    // from the cell above.
    final RoundBox roundBox;
    final GitObjects gitObjects;
    final TaskLifecycleStore taskRepository;
    final BestEffortClosingPush push;
    final SandboxLifecyclePass sandboxLifecyclePass;
    final ClaimEpochSource epochs;
    private final TimeEquipment time;

    /**
     * Canonical wiring over an already-built environments seam. Package-private (not {@code
     * private}) so daemon-free specs can inject a {@link ContainerEnvironments} over a scripted
     * fake docker CLI — the same seam discipline as {@code ContainerEnvironments}'s own
     * package-private constructor; production always goes through {@link ContainerRunSupportFactory#create}.
     */
    ContainerRunSupport(
            GitProcessRunner runner,
            Path cloneDir,
            String taskId,
            ContainerEnvironments environments,
            SandboxLifecyclePass sandboxLifecyclePass,
            ClaimEpochSource epochs) {
        this.runner = runner;
        this.cloneDir = cloneDir;
        this.taskId = taskId;
        this.branch = TaskIdSanitizer.branchName(taskId);
        this.environments = environments;
        this.epochs = epochs;
        this.roundBox = new RoundBox(environments::roundEnvironment, runner, cloneDir, taskId, rounds);
        this.gitObjects = GitObjects.open(
                cloneDir.resolve(".git"), Path.of(Objects.requireNonNull(System.getProperty("java.io.tmpdir"))));
        // The lifecycle push belongs to the adapter, not to this bundle's terminal boundaries
        // (FR1, FR6, design D1 of fix-lifecycle-push): every write through this repository is
        // replicated best-effort before it returns, so no caller here pushes by hand.
        // The run's one time equipment is the installation's, read from the box timing its
        // environments were built with (design D22 of supervise-daemon-loops-and-embed-dashboard):
        // the store's createdAt, its first push's suppressor, its infrastructure retry and the
        // round source all measure on the root's one time source, never one of their own.
        this.time = environments.timing().equipment();
        this.taskRepository = new PushBestEffortTaskLifecycleStore(
                new GitObjectsTaskRepository(
                        gitObjects, runner, cloneDir, time.clock(), epochs, this::currentDenialPosition),
                runner,
                cloneDir,
                new GitInfrastructureRetry(
                        time, GitInfrastructureRetry.DEFAULT_ATTEMPTS, GitInfrastructureRetry.DEFAULT_INITIAL_BACKOFF),
                time.clock());
        this.push = new BestEffortClosingPush(runner);
        this.sandboxLifecyclePass = sandboxLifecyclePass;
    }

    /**
     * The position the run's live environment last read its denial source up to — what a {@code
     * cannotExecute} park commits beside the escalation carrying the denials that read drained
     * (FR3 of fix-denial-attribution-durability), read from the round box the live box records now
     * (design D11 of harden-verification-integrity).
     *
     * <p>Empty whenever no round box is recorded: a park recorded after disposal, or before the
     * first round's box was built, has no source to ask and records no position — the resumed
     * run then re-reads the guard's log tail, which duplicates a denial rather than losing one.
     */
    private Optional<DenialCursor> currentDenialPosition() {
        return roundBox.current().flatMap(TaskExecutionEnvironment::denialCursor);
    }

    /**
     * The strict sandboxed persistence with the best-effort post-round push (FR5, FR21, FR22): the
     * round's record is built from objects in the factory clone, and only a round's own pending
     * commit is made in its running box (design D19 of harden-verification-integrity).
     */
    @Override
    public AttemptPersistence persistence() {
        var strict =
                new EnvironmentAttemptPersistence(roundBox, runner, cloneDir, gitObjects, rounds, epochs, time.clock());
        return new PushBestEffortAttemptPersistence(strict, push, cloneDir);
    }

    /** The adapter bundle {@link RunAssembly#withSandbox} swaps in. */
    @Override
    public SandboxRunPieces pieces(@Nullable PendingVerification pendingVerification, EnvironmentLaw law) {
        // One source per run: the attempt's verification box of its command checks, held until the
        // engine reports the chain's end, and each request's box of a program or judge check (D11);
        // both sources seal the run's law into every box they have created (D8 as amended 2026-12-04).
        var checkEnvironments = new SandboxCheckEnvironmentSource(environments, branch, law);
        return new SandboxRunPieces(
                new SandboxRoundEnvironmentSource(roundBox, law, runner, cloneDir, taskId, rounds, time.clock()),
                checkEnvironments,
                checkEnvironments,
                gitObjects,
                new RemoteAttemptDelivery(runner, cloneDir, taskId),
                rounds,
                pendingVerification,
                environments.diskProbe(),
                // The clone the harvest lands each snapshot in (D2 as amended 2026-12-04).
                GitAttemptChanges.in(runner, cloneDir));
    }

    /** The engine workspace of a sandboxed run: the round cell, never a host path (D15). */
    @Override
    public RecordedAttemptCommitWorkspace workspace() {
        return new RecordedAttemptCommitWorkspace(rounds);
    }

    /**
     * The factory-side lifecycle repository over bare git objects (FR25, D19), wrapped in the
     * best-effort lifecycle push (FR1 of fix-lifecycle-push).
     */
    @Override
    public TaskLifecycleStore taskRepository() {
        return taskRepository;
    }

    /**
     * The run's round box, for specs that drive a box directly. Not on {@link SandboxRunSupport}:
     * the port exposes the operations the use cases perform, not the live box they perform them
     * through.
     */
    RoundBox roundBox() {
        return roundBox;
    }

    /**
     * The salvage in the run's own live box, the one this tenure created and still holds — the
     * revocation stop's (FR15 of add-tracker-port), never a resume's: a resume reaches an earlier
     * tenure's box only through a salvage helper ({@link #salvageLeftovers}, design D20 of
     * harden-verification-integrity). Present only while the round box runs: once it was stopped
     * after its closing harvest it is no box to write into (design D13 as amended 2026-12-02). See
     * {@link #roundBox()} on visibility.
     */
    Optional<EnvironmentSalvage> liveSalvage() {
        return roundBox.running().isPresent()
                ? Optional.of(new EnvironmentSalvage(
                        new LeasedEnvironment(roundBox::requireCurrent), epochs, salvageImport()))
                : Optional.empty();
    }

    /**
     * The one landing of a box's salvage, for both environments a salvage runs in: the factory
     * writes the salvage commit from the box's harvested content (design D21 of
     * harden-verification-integrity).
     */
    private SalvageImport salvageImport() {
        return new SalvageImport(runner, cloneDir, gitObjects, epochs, time.clock());
    }

    /** The snapshot-without-state classifier of resume (FR21, D15); see {@link #roundBox()} on visibility. */
    SnapshotTipCheck snapshotTipCheck() {
        return new SnapshotTipCheck(runner, cloneDir);
    }

    /** The task branch name, {@code gnomish/<sanitized taskId>}; see {@link #roundBox()} on visibility. */
    String branch() {
        return branch;
    }

    /**
     * The task's first box (FR6): the round box of the round about to open on the branch tip — a box
     * is never entered again (design D11, D12 of harden-verification-integrity).
     */
    @Override
    public TaskExecutionEnvironment firstBox(EnvironmentLaw law) {
        return roundBox.first(law);
    }

    /**
     * The resume's salvage (FR6; design D20, D21 of harden-verification-integrity): every round box
     * an earlier tenure left has its leftovers committed by the unchanged salvage script and its
     * {@code HEAD} harvested in a salvage helper over its volume, the factory writes the salvage
     * commit from that content, then the helper is disposed, and the box with it only when its
     * content is on the branch — no live box asked for.
     */
    @Override
    public void salvageLeftovers(String taskId) {
        environments.salvageKept(
                branch,
                helper -> new EnvironmentSalvage(helper, epochs, salvageImport())
                        .salvageHarvested(taskId)
                        .settled());
        // A landed salvage commit is a closing commit, already landed with its register (design
        // D13 of tighten-spec-contract, D21); either way the clone's two refs go as they are.
        push.pushBestEffort(cloneDir, taskId);
    }

    /** The kept boxes released unsalvaged over an interrupted verification (design D20, D22). */
    @Override
    public void releaseLeftovers() {
        environments.releaseKept();
    }

    /** The snapshot-without-state classifier of resume (FR21, D15). */
    @Override
    public Optional<PendingVerification> pendingVerification() {
        return snapshotTipCheck().inspect(taskId);
    }

    /** Runs the startup orphan sweep (FR11, NFR-R2). Delegated to {@link ContainerRunTermination}. */
    @Override
    public void sweepOrphans() {
        ContainerRunTermination.sweepOrphans(this);
    }

    /** Completed terminal boundary (D19). Delegated to {@link ContainerRunTermination}. */
    @Override
    public void completeAndDispose(TaskOutcome.Completed completed) {
        ContainerRunTermination.completeAndDispose(this, completed);
    }

    /** The completion's destructive last step (FR10). Delegated to {@link ContainerRunTermination}. */
    @Override
    public void finishCleanup() {
        ContainerRunTermination.finishCleanup(this);
    }

    /** The park's durable intent (FR10, D12). Delegated to {@link ContainerRunTermination}. */
    @Override
    public void recordPark(TaskOutcome outcome, TrackerWrite trackerWrite) {
        ContainerRunTermination.recordPark(this, outcome, trackerWrite);
    }

    /** The terminal write's receipt (FR10). Delegated to {@link ContainerRunTermination}. */
    @Override
    public void confirmTerminalWrite() {
        ContainerRunTermination.confirmTerminalWrite(this);
    }

    /** Aborted terminal boundary (D19). Delegated to {@link ContainerRunTermination}. */
    @Override
    public void recordAborted(TaskOutcome.Aborted outcome) {
        ContainerRunTermination.recordAborted(this, outcome);
    }

    /** Keep semantics for a run that ended without disposing. Delegated to {@link ContainerRunTermination}. */
    @Override
    public void keepStopped() {
        ContainerRunTermination.keepStopped(this);
    }

    /** Reads the last durably committed {@code state.json} (FR17). Delegated to {@link ContainerTipReader}. */
    @Override
    public TaskState readFinalState() {
        return ContainerTipReader.readFinalState(this);
    }

    /** The recorded state at the branch tip, or the initial state (FR6). Delegated to {@link ContainerTipReader}. */
    @Override
    public TaskState readStateOrInitial(String firstStage) {
        return ContainerTipReader.readStateOrInitial(this, firstStage);
    }

    /** Reads the branch tip's {@code task.json} (FR17). Delegated to {@link ContainerTipReader}. */
    @Override
    public TaskRecord readTaskJson() {
        return ContainerTipReader.readTaskJson(this);
    }

    /** Disposes a kept environment left by a previous instance ({@code --discard-work}, FR6). */
    @Override
    public void disposeExistingEnvironment() {
        ContainerRunTermination.disposeExistingEnvironment(this);
    }

    /**
     * The tracker-take revocation salvage protocol (FR15 of add-tracker-port), its leftovers settled
     * by the one no-salvage rule (design D22 of migrate-verify-to-executor-contract): a salvage in the
     * live box only while it runs, and after its stop a push with no salvage (design D13 as amended).
     *
     * <p>{@code @DoNotMutate} for the "out-of-process delegation" reason of
     * `.claude/rules/testing.md`: both calls are real Docker/git subprocess delegations whose
     * observable effect in a daemon-free unit test is indistinguishable from a no-op — salvage
     * over a real environment and a best-effort push both need a live box and a real remote to
     * observe. {@code ContainerLifecycleCoverageGapsE2ESpec} — the Docker+Gitea-gated spec written
     * for task 5.2's revocation path, which {@code TakeContainerEngineExecutionSpec} covers only
     * as far as the CALLER's hand-off over a stub — is where this method is genuinely exercised
     * end to end, mirroring {@link SandboxLifecyclePassFactory}'s own exemption for the same
     * reason.
     */
    @Override
    @DoNotMutate
    public RevocationLeftovers revocationSalvageAndPush(String taskId) {
        RevocationLeftovers leftovers =
                NoSalvageOverVerification.inLiveBox(liveSalvage(), pendingVerification(), taskId);
        push.pushBestEffort(cloneDir, taskId);
        return leftovers;
    }
}
