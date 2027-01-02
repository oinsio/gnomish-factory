package com.github.oinsio.gnomish.adapter.agent;

import com.github.oinsio.gnomish.app.describe.ProgramChannel;
import com.github.oinsio.gnomish.app.port.agent.NoOpenRoundException;
import com.github.oinsio.gnomish.app.port.agent.RoundEnvironmentSource;
import com.github.oinsio.gnomish.app.port.agent.RoundHold;
import com.github.oinsio.gnomish.app.port.agent.TerminalClose;
import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace;
import com.github.oinsio.gnomish.domain.engine.port.RoundIdentity;
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor;
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist;
import com.github.oinsio.gnomish.sandbox.EnvironmentLaw;
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment;
import com.github.oinsio.gnomish.sandbox.environment.HostTaskExecutionEnvironment;
import com.github.oinsio.gnomish.subprocess.ProcessLaunch;
import java.nio.file.Path;
import java.time.InstantSource;
import java.util.Map;

/**
 * The host-mode {@link RoundEnvironmentSource} (G4, D20: host isolation
 * mechanics unchanged): a fresh {@link HostTaskExecutionEnvironment} over the
 * {@link DirectoryWorkspace} root per round, with the round's answer file in
 * that environment's factory-private scratch area ({@link ProgramChannel#freshPath},
 * named to the agent in {@link ProgramChannel#ANSWER_FILE_VARIABLE}), outside the
 * workspace and gone with the round's scratch area (FR9 of
 * extract-agent-round-runner, design D3: the answer file has no transport of its
 * own). That path serves the in-place run: a git-mode host round names the in-branch file
 * instead, through the decoration described below (design D22 of add-signal-transitions). Rounds close with no snapshot: host mode keeps the single round commit
 * (FR21). The round's answer is read by its executor before the close; the close and the
 * discard each dispose the environment with its scratch area (design D14 of
 * extract-agent-round-runner).
 *
 * <p>The source holds its open round in a {@link RoundHold} (D11, D14 as amended 2026-11-25): a
 * second open while one is held is refused before anything is materialized; a round that went
 * pending keeps its environment and scratch area, and a poll is handed that same round by {@link
 * #continueRound}, never a new environment; with no held round a poll is refused — this source has
 * no cell, so it restores no round.
 *
 * <p>This source mints no round token: it has no git and needs none, because undecorated it serves
 * the in-place run only, whose workspace need not be a repository ({@code cli/manual-run}, "In-place
 * mode needs no git"), so its {@link #identity()} is {@link RoundIdentity#inPlace()}. A git-mode
 * host run decorates it with {@code com.github.oinsio.gnomish.adapter.git.MidRoundPushRounds}, the
 * one piece of the host wiring that holds git, which mints the round token over the worktree tip
 * through the minting step it shares with the box source ({@code RoundTokenMint}) and names its own cell as the identity (FR21 of
 * define-executor-contract, design D13: the tip reader only the git-mode wiring passes). The same
 * decoration names the round's answer file in the envelope by that token, as the box source does.
 *
 * <p>Kept in sync with {@code com.github.oinsio.gnomish.adapter.git.SandboxRoundEnvironmentSource}
 * (no shared classpath between {@code adapters/agent} and {@code adapters/git}). What the two hold alike for every
 * medium — an open round names its answer path in {@code GNOMISH_ANSWER_FILE}, a round listener
 * and the identity it opened under; a close ends the round's environment duties and a discard after
 * it is a no-op; a discard leaves no scratch area of the round's own; a second open while a round is
 * open is refused, a poll with no open round is refused, and a poll's round names the identity, the
 * environment and the answer path the round opened with (D14 as amended 2026-11-25) — is pinned by the port contract
 * {@code RoundEnvironmentSourceContract}, which both modules run. What stays in sync by hand is what
 * that contract does not hold: the answer path is one round's own, never read across rounds (here,
 * for the in-place run, by a per-round scratch directory disposed at the close or the discard; there,
 * and in this source's git-mode decoration, by a path named after the round token); it stays readable at the path the open named until the close, where the round's
 * executor reads it; and the close's durable effect is the mode's own (FR4, FR21 of
 * add-sandbox-core: none on the host, whose round commit is the persistence's; in the box the
 * snapshot commit and its harvest).
 *
 * <p>Implements FR2, FR4 of add-sandbox-core; FR21 of define-executor-contract; FR9, FR10 of
 * extract-agent-round-runner; FR1 of harden-verification-integrity.
 */
public final class HostRoundEnvironmentSource implements RoundEnvironmentSource {

    /** The executor word the host round's answer file is named after in its scratch area. */
    private static final String ANSWER_NAME = "agent-cli";

    private final InstantSource clock;
    private final ChildEnvAllowlist childEnv;
    private final EnvironmentLaw law;
    private final RoundHold<HostRound> hold = new RoundHold<>();

    /**
     * @param clock the exec start-instant source; never null
     * @param childEnv the run's layered child-env allowlist (D6, FR9); never null
     * @param law the run's opened law, sealed into each round's environment right after its
     *     materialize (design D8 as amended 2026-12-04 of harden-verification-integrity); never null
     */
    public HostRoundEnvironmentSource(InstantSource clock, ChildEnvAllowlist childEnv, EnvironmentLaw law) {
        this.clock = clock;
        this.childEnv = childEnv;
        this.law = law;
    }

    @Override
    public Round openRound(StageExecutor.Request request) {
        hold.refuseOpenWhileHeld();
        var workspace = (DirectoryWorkspace) request.workspace();
        var environment = new HostTaskExecutionEnvironment(workspace.root(), clock, childEnv, ProcessLaunch.grouped());
        // A round's environment has a scratch area, as a box round's has: a program executor names
        // its result files under it (FR5 of define-executor-contract). The host one leaves with the
        // round, at its close or its discard.
        environment.materialize("round:" + request.context().taskId(), null);
        try {
            law.seal(environment);
        } catch (RuntimeException e) {
            environment.dispose(); // no round was opened, so no close or discard will remove the scratch
            throw e;
        }
        return hold.hold(new HostRound(environment, ProgramChannel.freshPath(environment, ANSWER_NAME, "answer")));
    }

    /** The held round, its environment and scratch area as it opened; refused when none is held. */
    @Override
    public Round continueRound(StageExecutor.Request request) {
        return hold.held()
                .orElseThrow(() -> new NoOpenRoundException(request.stage().name(), request.attempt()));
    }

    /** The in-place identity: undecorated, this source serves the git-less in-place run. */
    @Override
    public RoundIdentity identity() {
        return RoundIdentity.inPlace();
    }

    /**
     * One host round: its environment, materialized at the open, and the answer file in that
     * environment's scratch area.
     */
    private final class HostRound implements Round {

        private final TaskExecutionEnvironment environment;
        private final String answerFile;

        private HostRound(TaskExecutionEnvironment environment, String answerFile) {
            this.environment = environment;
            this.answerFile = answerFile;
        }

        @Override
        public TaskExecutionEnvironment environment() {
            return environment;
        }

        @Override
        public Path answerFilePath() {
            return Path.of(answerFile);
        }

        @Override
        public Map<String, String> answerEnvFragment() {
            return Map.of(ProgramChannel.ANSWER_FILE_VARIABLE, answerFile);
        }

        @Override
        public void goPending() {
            // A git-mode host round that went pending is snapshotted by the stage chain's decoration
            // (D11 of extract-agent-round-runner); the round stays open with its environment and
            // scratch area, which the polls run in.
        }

        @Override
        public void closeRound(TerminalClose close) {
            // Host rounds close in persistence (FR21), and a git-mode host round that completed is
            // snapshotted by the stage chain's decoration, which acts on the result itself (design D22
            // of migrate-verify-to-executor-contract): the close names nothing here. The executor read
            // the answer file before the close; the round's scratch area leaves now.
            end();
        }

        @Override
        public void discard() {
            end();
        }

        private void end() {
            hold.release(this);
            environment.dispose();
        }
    }
}
