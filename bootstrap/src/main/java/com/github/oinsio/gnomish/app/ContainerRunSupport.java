package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.adapter.git.BestEffortClosingPush;
import com.github.oinsio.gnomish.adapter.git.EnvironmentSalvage;
import com.github.oinsio.gnomish.adapter.git.FactoryRegisterRead;
import com.github.oinsio.gnomish.adapter.git.GitInfrastructureRetry;
import com.github.oinsio.gnomish.adapter.git.GitObjectsTaskRepository;
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner;
import com.github.oinsio.gnomish.adapter.git.OriginReconciliation;
import com.github.oinsio.gnomish.adapter.git.PushBestEffortTaskLifecycleStore;
import com.github.oinsio.gnomish.adapter.git.RoundBox;
import com.github.oinsio.gnomish.adapter.git.SalvageImport;
import com.github.oinsio.gnomish.adapter.git.SnapshotTipCheck;
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer;
import com.github.oinsio.gnomish.app.port.git.PendingVerification;
import com.github.oinsio.gnomish.app.port.git.RecordedTask;
import com.github.oinsio.gnomish.app.port.git.RevocationLeftovers;
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore;
import com.github.oinsio.gnomish.app.port.run.SandboxRunPieces;
import com.github.oinsio.gnomish.app.port.run.SandboxRunSupport;
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource;
import com.github.oinsio.gnomish.app.serve.SandboxLifecyclePass;
import com.github.oinsio.gnomish.app.workspace.RecordedAttemptCommitWorkspace;
import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.domain.engine.TaskOutcome;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.domain.engine.TrackerWrite;
import com.github.oinsio.gnomish.domain.engine.port.AttemptPersistence;
import com.github.oinsio.gnomish.gitobjects.GitObjects;
import com.github.oinsio.gnomish.sandbox.EnvironmentLaw;
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment;
import com.github.oinsio.gnomish.sandbox.environment.ContainerEnvironments;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * One container run's collaborators (the integration pass of add-sandbox-core) and the single
 * realization of {@link SandboxRunSupport}: every adapter it names stops here (task 4.4, D12 of
 * split-into-modules). Built once per run when the task branch exists, it assembles the lifecycle
 * store over bare git objects (D19) and hands each port operation to its owner: {@link
 * ContainerRounds}, {@link ContainerLeftovers} (whose kept boxes end in {@link KeptGuardDenialsStep},
 * design D16 of fix-egress-denial-channel), {@link ContainerRunTermination}, {@link ContainerTipReader}.
 *
 * <p>Implements FR3, FR5, FR6, FR12, FR21, FR25 of add-sandbox-core; FR13 of
 * make-checkpoint-gate-durable; FR18, FR22 of supervise-daemon-loops-and-embed-dashboard; FR16,
 * FR17 of fix-egress-denial-channel.
 */
final class ContainerRunSupport implements SandboxRunSupport {

    final ContainerEnvironments environments;
    private final TaskLifecycleStore taskRepository;
    private final ContainerRounds rounds;
    private final ContainerTipReader reader;
    private final ContainerSalvage salvage;
    private final ContainerLeftovers leftovers;
    private final ContainerRunTermination termination;

    /** Package-private so daemon-free specs can inject environments over a scripted docker CLI. */
    ContainerRunSupport(
            GitProcessRunner runner,
            Path cloneDir,
            String taskId,
            ContainerEnvironments environments,
            SandboxLifecyclePass sandboxLifecyclePass,
            ClaimEpochSource epochs) {
        this.environments = environments;
        var push = new BestEffortClosingPush(runner);
        var gitObjects = GitObjects.open(
                cloneDir.resolve(".git"), Path.of(Objects.requireNonNull(System.getProperty("java.io.tmpdir"))));
        var time = environments.timing().equipment();
        var repository = new GitObjectsTaskRepository(gitObjects, runner, cloneDir, time.clock(), epochs);
        // Every write is pushed before it returns: no caller pushes a lifecycle commit (D1 of fix-lifecycle-push).
        var retry = new GitInfrastructureRetry(
                time, GitInfrastructureRetry.DEFAULT_ATTEMPTS, GitInfrastructureRetry.DEFAULT_INITIAL_BACKOFF);
        this.taskRepository = new PushBestEffortTaskLifecycleStore(repository, runner, cloneDir, retry, time.clock());
        this.rounds = new ContainerRounds(runner, cloneDir, taskId, environments, gitObjects, epochs, push);
        var tips = new SnapshotTipCheck(runner, cloneDir);
        this.reader = new ContainerTipReader(new FactoryRegisterRead(runner), tips, gitObjects, cloneDir, taskId);
        var landing = new SalvageImport(runner, cloneDir, gitObjects, epochs, time.clock());
        this.salvage = new ContainerSalvage(rounds.box(), epochs, landing);
        // The denials commit goes through the undecorated writer: the step pushes it itself (D16).
        var settlement = new KeptGuardDenialsStep(taskId, cloneDir, repository, push, reader);
        this.leftovers = new ContainerLeftovers(
                environments, TaskIdSanitizer.branchName(taskId), salvage, settlement, reader, push, cloneDir);
        var origin = new OriginReconciliation(runner);
        this.termination = new ContainerRunTermination(
                sandboxLifecyclePass, rounds, taskRepository, reader, origin, cloneDir, taskId);
    }

    @Override
    public AttemptPersistence persistence() {
        return rounds.persistence();
    }

    @Override
    public SandboxRunPieces pieces(@Nullable PendingVerification pendingVerification, EnvironmentLaw law) {
        return rounds.pieces(pendingVerification, law);
    }

    @Override
    public RecordedAttemptCommitWorkspace workspace() {
        return rounds.workspace();
    }

    @Override
    public TaskLifecycleStore taskRepository() {
        return taskRepository;
    }

    /** The run's round box, for specs that drive a box directly; the port exposes no live box. */
    RoundBox roundBox() {
        return rounds.box();
    }

    /** The salvage in the run's own live box, for specs; see {@link ContainerSalvage#live}. */
    Optional<EnvironmentSalvage> liveSalvage() {
        return salvage.live();
    }

    @Override
    public TaskExecutionEnvironment firstBox(EnvironmentLaw law) {
        return rounds.firstBox(law);
    }

    @Override
    public void salvageLeftovers(String taskId) {
        leftovers.salvageKept(taskId);
    }

    @Override
    public List<Denial> releaseLeftovers() {
        return leftovers.releaseKept();
    }

    @Override
    public void disposeExistingEnvironment() {
        leftovers.disposeKept();
    }

    @Override
    public Optional<PendingVerification> pendingVerification() {
        return reader.pendingVerification();
    }

    @Override
    public void sweepOrphans() {
        termination.sweepOrphans();
    }

    @Override
    public void completeAndDispose(TaskOutcome.Completed completed) {
        termination.completeAndDispose(completed);
    }

    @Override
    public void finishCleanup() {
        termination.finishCleanup();
    }

    @Override
    public void recordPark(TaskOutcome outcome, TrackerWrite trackerWrite) {
        termination.recordPark(outcome, trackerWrite);
    }

    @Override
    public void confirmTerminalWrite() {
        termination.confirmTerminalWrite();
    }

    @Override
    public void recordAborted(TaskOutcome.Aborted outcome) {
        termination.recordAborted(outcome);
    }

    @Override
    public void keepStopped() {
        termination.keepStopped();
    }

    @Override
    public TaskState readFinalState() {
        return reader.readFinalState();
    }

    @Override
    public RecordedTask readRecordedTask() {
        return reader.readRecordedTask();
    }

    @Override
    public RevocationLeftovers revocationSalvageAndPush(String taskId) {
        return leftovers.settleRevocation(taskId);
    }
}
