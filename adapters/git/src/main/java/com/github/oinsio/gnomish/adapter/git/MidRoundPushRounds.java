package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.git.TaskIdSanitizer;
import com.github.oinsio.gnomish.app.port.agent.AgentProgressListener;
import com.github.oinsio.gnomish.app.port.agent.NoOpenRoundException;
import com.github.oinsio.gnomish.app.port.agent.RoundEnvironmentSource;
import com.github.oinsio.gnomish.app.port.agent.RoundHold;
import com.github.oinsio.gnomish.app.port.agent.TerminalClose;
import com.github.oinsio.gnomish.app.port.git.CurrentRound;
import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace;
import com.github.oinsio.gnomish.domain.engine.AttemptKey;
import com.github.oinsio.gnomish.domain.engine.RoundToken;
import com.github.oinsio.gnomish.domain.engine.port.RoundIdentity;
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor;
import com.github.oinsio.gnomish.logtext.RepeatSuppressor;
import java.nio.file.Path;
import java.time.InstantSource;
import java.util.Map;

/**
 * Decorates the host {@link RoundEnvironmentSource} for a git-mode host run: every round opens on
 * a round token minted over the task worktree's tip (FR21 of define-executor-contract, design
 * D13), and carries a fresh {@link MidRoundPushListener} (FR1, FR2, design D1 of
 * wire-host-mid-round-push). {@code openRound} first opens the round in the run's {@link CurrentRound}
 * it was handed, over the worktree's {@code HEAD} — the tip the round opens on — through the one
 * minting step {@link RoundTokenMint}, shared with {@link SandboxRoundEnvironmentSource}; that cell is
 * what {@link #identity()} names to the engine. Then it delegates to the host source and wraps the returned {@code Round} so {@code
 * roundListener()} returns the push listener built from the request's own facts — worktree root
 * from the {@link DirectoryWorkspace}, taskId from the {@code TaskContext}, stage name, the
 * attempt number as the round, the branch via {@link TaskIdSanitizer#branchName}. {@code
 * openRound} is called exactly once per round — a round's {@code start}; its polls never open it
 * again, they take the held round from {@link #continueRound} (design D11, D14 of
 * extract-agent-round-runner, as amended 2026-11-25) — so the listener's documented
 * one-instance-per-round lifecycle falls out of the seam's own cadence: one token minted, one
 * listener, from the open to the close or the discard. A second open while a round is held is
 * refused before anything is minted; a poll with no held round continues the pending round the run's
 * cell was restored with ({@link RestoredPendingRound}), over the cell's token and the host
 * environment at the worktree, which stands at the registered commit, with no mint — or is refused.
 * {@code goPending}, the close and the discard pass through to the host round.
 *
 * <p>The round's answer file is this decoration's too. Host git mode is a branch mode, so the file is
 * the one the box's round names, {@link BranchDecisionFile}: a path under the envelope, relative to the
 * worktree, named by the round's stage, attempt and token. It rides the round's snapshot and commits,
 * so a resuming instance reads the round's signal or question from the branch. The scratch file the
 * host source names serves the in-place run only (design D16, D22 of add-signal-transitions).
 *
 * <p>The {@code Workspace} cast mirrors the identical cast in {@code
 * com.github.oinsio.gnomish.adapter.agent.HostRoundEnvironmentSource}: host-mode requests carry
 * a {@link DirectoryWorkspace} by construction, and any future workspace generalization has to
 * visit both files (design, Risks).
 *
 * <p>The minting sits here, not in {@code HostRoundEnvironmentSource}, because this decoration is
 * the one piece of the host wiring that holds git and is applied only on the git-mode paths: the
 * bare host source, in {@code adapters/agent}, has no git edge and also serves the in-place run,
 * which needs no git. The cell is not its own (design D22 of migrate-verify-to-executor-contract): the
 * run preparation constructs one per run and hands it here and to the run's persistence, so the round
 * this source opens is the round the snapshot closes and the persistence bases its boundary on.
 *
 * <p>Implements FR1, FR2, NFR-O1, NFR-P1 of wire-host-mid-round-push; FR21 of
 * define-executor-contract; M1, FR9, FR10 of extract-agent-round-runner; FR5, NFR-R1 of
 * add-signal-transitions.
 */
public final class MidRoundPushRounds implements RoundEnvironmentSource {

    private final RoundEnvironmentSource host;
    private final GitRunner runner;

    /** The run's round cell: each round is opened here over the worktree tip it opens on. */
    private final CurrentRound rounds;

    /** The one minting of a fresh round's token, opening it in {@link #rounds}. */
    private final RoundTokenMint mint;

    /** The open round, from its open to its close or discard (D14 as amended 2026-11-25). */
    private final RoundHold<PushRound> hold = new RoundHold<>();

    /**
     * Shared by every round of this task (FR4 of harden-logging-observability, design D4): the
     * listener is per-round, but a tip that cannot be resolved is one fault whether it spans
     * polls of one round or rounds of one task, and a per-round suppressor would re-announce it
     * each time. Built here rather than injected — this decorator is constructed once per run
     * (one {@code decorate} of the host-git decoration per {@code assemble}), so it is the
     * owner the round's {@link MidRoundPollContext} borrows it from, the same shape {@code
     * SandboxRoundEnvironmentSource.harvestSuppressor} records — on the composition root's time
     * source (FR18 of supervise-daemon-loops-and-embed-dashboard).
     */
    private final RepeatSuppressor pushSuppressor;

    /**
     * @param host the host round source being decorated; never null
     * @param runner the git subprocess runner the listeners poll and push through; never null
     * @param clock the time source the task's push-failure suppressor measures on; never null
     * @param rounds the run's round cell, built by the run preparation; never null
     */
    public MidRoundPushRounds(RoundEnvironmentSource host, GitRunner runner, InstantSource clock, CurrentRound rounds) {
        this.host = host;
        this.runner = runner;
        this.rounds = rounds;
        this.mint = new RoundTokenMint(runner, rounds);
        this.pushSuppressor = RepeatSuppressor.withDefaultRollUp(clock);
    }

    @Override
    public Round openRound(StageExecutor.Request request) {
        hold.refuseOpenWhileHeld();
        var workspace = (DirectoryWorkspace) request.workspace();
        // A git-mode host round's identity (FR21 of define-executor-contract): the worktree's HEAD as
        // the round opens — a failed resolution fails the round's open rather than recording a round
        // under nothing.
        RoundToken openedOn = mint.openOnHead(workspace.root());
        return hold.hold(round(host.openRound(request), request, openedOn));
    }

    /**
     * The held round; else, on a resuming instance, the pending round the run's cell was restored
     * with, in a host environment over the worktree and with its push listener over the cell's token,
     * none minted; else refused.
     */
    @Override
    public Round continueRound(StageExecutor.Request request) {
        var held = hold.held();
        if (held.isPresent()) {
            return held.get();
        }
        RoundToken restored = RestoredPendingRound.token(hold, rounds)
                .orElseThrow(() -> new NoOpenRoundException(request.stage().name(), request.attempt()));
        return hold.hold(round(host.openRound(request), request, restored));
    }

    /** {@code opened} as the round of {@code token}, live or restored: both name the same answer file. */
    private PushRound round(Round opened, StageExecutor.Request request, RoundToken token) {
        var key = new AttemptKey(request.context().taskId(), request.stage().name(), request.attempt());
        return new PushRound(opened, BranchDecisionFile.open(key, token), listener(request, token));
    }

    private MidRoundPushListener listener(StageExecutor.Request request, RoundToken openedOn) {
        var workspace = (DirectoryWorkspace) request.workspace();
        String taskId = request.context().taskId();
        return new MidRoundPushListener(
                runner,
                workspace.root(),
                request.stage().name(),
                request.attempt(),
                openedOn,
                new MidRoundPollContext(taskId, TaskIdSanitizer.branchName(taskId), pushSuppressor));
    }

    /** The run's round cell, filled by every {@link #openRound}: the engine stamps its token. */
    @Override
    public RoundIdentity identity() {
        return rounds;
    }

    /**
     * The host round with its push listener and its answer file in the envelope; everything else
     * delegates, and the close and the discard let the decoration's hold go.
     */
    private final class PushRound implements Round {

        private final Round host;
        private final BranchDecisionFile.Handle answerFile;
        private final MidRoundPushListener listener;

        private PushRound(Round host, BranchDecisionFile.Handle answerFile, MidRoundPushListener listener) {
            this.host = host;
            this.answerFile = answerFile;
            this.listener = listener;
        }

        @Override
        public com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment environment() {
            return host.environment();
        }

        @Override
        public Path answerFilePath() {
            return Path.of(answerFile.relativePath());
        }

        @Override
        public Map<String, String> answerEnvFragment() {
            return answerFile.envFragment();
        }

        @Override
        public AgentProgressListener roundListener() {
            return listener;
        }

        @Override
        public void goPending() {
            host.goPending();
        }

        @Override
        public void closeRound(TerminalClose close) {
            hold.release(this);
            host.closeRound(close);
        }

        @Override
        public void discard() {
            hold.release(this);
            host.discard();
        }
    }
}
