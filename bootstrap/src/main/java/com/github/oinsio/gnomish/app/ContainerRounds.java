package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.adapter.check.SandboxCheckEnvironmentSource;
import com.github.oinsio.gnomish.adapter.git.BestEffortClosingPush;
import com.github.oinsio.gnomish.adapter.git.EnvironmentAttemptPersistence;
import com.github.oinsio.gnomish.adapter.git.GitAttemptChanges;
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner;
import com.github.oinsio.gnomish.adapter.git.PushBestEffortAttemptPersistence;
import com.github.oinsio.gnomish.adapter.git.RemoteAttemptDelivery;
import com.github.oinsio.gnomish.adapter.git.RoundBox;
import com.github.oinsio.gnomish.adapter.git.SandboxRoundEnvironmentSource;
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer;
import com.github.oinsio.gnomish.app.port.git.CurrentRound;
import com.github.oinsio.gnomish.app.port.git.PendingVerification;
import com.github.oinsio.gnomish.app.port.run.SandboxRunPieces;
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource;
import com.github.oinsio.gnomish.app.workspace.RecordedAttemptCommitWorkspace;
import com.github.oinsio.gnomish.domain.engine.port.AttemptPersistence;
import com.github.oinsio.gnomish.gitobjects.GitObjects;
import com.github.oinsio.gnomish.sandbox.EnvironmentLaw;
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment;
import com.github.oinsio.gnomish.sandbox.environment.ContainerEnvironments;
import java.nio.file.Path;
import java.time.InstantSource;
import org.jspecify.annotations.Nullable;

/**
 * The rounds of one container run: the run's one round cell (design D10 of
 * make-checkpoint-gate-durable), the round box keyed by the round's token (design D11 of
 * harden-verification-integrity), and what a round is opened, recorded and verified through — the
 * round source, the sandboxed persistence with its best-effort push (FR5, FR21, FR22 of
 * add-sandbox-core), the engine workspace over the cell (D15), and the check boxes of the run's
 * law (D8 as amended 2026-12-04). Built once per run by {@link ContainerRunSupport}, which hands
 * the port's round operations here.
 *
 * <p>The cell is constructed here and nowhere else in the container mode, so no reader of a round
 * holds a second one (FR19, design D22 of migrate-verify-to-executor-contract): the round source
 * opens each round in it, the snapshot closes it, the run's assembly restores an interrupted one,
 * and the persistence and the check workspace read the closed round from it.
 *
 * <p>Implements FR3, FR5, FR6, FR21 of add-sandbox-core; FR13 of make-checkpoint-gate-durable.
 */
final class ContainerRounds {

    private final GitProcessRunner runner;
    private final Path cloneDir;
    private final String taskId;
    private final ContainerEnvironments environments;
    private final GitObjects gitObjects;
    private final ClaimEpochSource epochs;
    private final BestEffortClosingPush push;
    // The installation's one time source, read from the box timing the environments were built
    // with (design D22 of supervise-daemon-loops-and-embed-dashboard).
    private final InstantSource clock;
    private final CurrentRound rounds = new CurrentRound();
    private final RoundBox box;

    ContainerRounds(
            GitProcessRunner runner,
            Path cloneDir,
            String taskId,
            ContainerEnvironments environments,
            GitObjects gitObjects,
            ClaimEpochSource epochs,
            BestEffortClosingPush push) {
        this.runner = runner;
        this.cloneDir = cloneDir;
        this.taskId = taskId;
        this.environments = environments;
        this.gitObjects = gitObjects;
        this.epochs = epochs;
        this.push = push;
        this.clock = environments.timing().equipment().clock();
        // The round box reads where to create a box from the cell above.
        this.box = new RoundBox(environments::roundEnvironment, runner, cloneDir, taskId, rounds);
    }

    /** The run's round box, which the salvage of its live box is built over. */
    RoundBox box() {
        return box;
    }

    /** Disposes the round box: the completion's first step, after the last in-box commit (D19). */
    void dispose() {
        box.dispose();
    }

    /** Stops every round container of the task, volume and network kept (keep semantics, FR6). */
    void stopKeeping() {
        environments.stopKeeping();
    }

    /**
     * The strict sandboxed persistence with the best-effort post-round push: the round's record is
     * built from objects in the factory clone, and only a round's own pending commit is made in its
     * running box (design D19 of harden-verification-integrity).
     */
    AttemptPersistence persistence() {
        var strict = new EnvironmentAttemptPersistence(box, runner, cloneDir, gitObjects, rounds, epochs, clock);
        return new PushBestEffortAttemptPersistence(strict, push, cloneDir);
    }

    /** The adapter bundle {@link RunAssembly#withSandbox} swaps in. */
    SandboxRunPieces pieces(@Nullable PendingVerification pendingVerification, EnvironmentLaw law) {
        // One source per run: the attempt's verification box of its command checks, held until the
        // engine reports the chain's end, and each request's box of a program or judge check (D11);
        // both sources seal the run's law into every box they have created (D8 as amended 2026-12-04).
        var checkEnvironments =
                new SandboxCheckEnvironmentSource(environments, TaskIdSanitizer.branchName(taskId), law);
        return new SandboxRunPieces(
                new SandboxRoundEnvironmentSource(box, law, runner, cloneDir, taskId, rounds, clock),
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
    RecordedAttemptCommitWorkspace workspace() {
        return new RecordedAttemptCommitWorkspace(rounds);
    }

    /**
     * The task's first box (FR6): the round box of the round about to open on the branch tip — a box
     * is never entered again (design D11, D12 of harden-verification-integrity).
     */
    TaskExecutionEnvironment firstBox(EnvironmentLaw law) {
        return box.first(law);
    }
}
