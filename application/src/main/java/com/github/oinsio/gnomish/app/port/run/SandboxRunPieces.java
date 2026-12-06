package com.github.oinsio.gnomish.app.port.run;

import com.github.oinsio.gnomish.app.port.agent.RoundEnvironmentSource;
import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentSource;
import com.github.oinsio.gnomish.app.port.check.FreshBoxSource;
import com.github.oinsio.gnomish.app.port.git.AttemptClone;
import com.github.oinsio.gnomish.app.port.git.CurrentRound;
import com.github.oinsio.gnomish.app.port.git.PendingVerification;
import com.github.oinsio.gnomish.domain.engine.port.AttemptDelivery;
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskProbe;
import com.github.oinsio.gnomish.gitobjects.GitObjects;
import org.jspecify.annotations.Nullable;

/**
 * The sandboxed-run adapter bundle the run assembly swaps in
 * for the host defaults when a run executes in container mode (the integration
 * pass of add-sandbox-core): the executor's round source (a box per round, in-branch
 * decision file, snapshot-closed rounds — FR21, FR23), the check environment
 * source (the attempt's verification box, and the receiver of the verify chain's end — design D11
 * of harden-verification-integrity), the fresh box of each verdict request —
 * a {@code program} check's and a {@code judge} check's alike (design D2 of
 * extract-agent-round-runner) — the
 * factory clone's bare-object reader for builtin checks (FR21, D15), the
 * external-check delivery precondition (FR21), and the run's round cell
 * with an optionally pending interrupted verification found on resume
 * (FR21, D15; design D10 of make-checkpoint-gate-durable).
 *
 * <p>Every member is a port or a value type: the bundle names what a sandboxed run supplies,
 * never which backend supplies it (task 4.4, D12 of split-into-modules).
 *
 * <p>Implements FR4, FR13, FR15, FR21, FR23 of add-sandbox-core; FR13, FR15 of
 * make-checkpoint-gate-durable; FR3, NFR-S1 of migrate-verify-to-executor-contract; FR4 of
 * extract-agent-round-runner; FR3, FR4, FR15 of harden-verification-integrity.
 *
 * @param executorRounds the executor's round environment source; never null
 * @param checkEnvironments the command-check environment source, also the run's {@code
 *     VerifyChainEnd}: the engine's ports and the command runner take this one instance; never null
 * @param freshBoxes the box of each request of a {@code program} or {@code judge} verdict check, by
 *     the executor's grant (design D6, D11 of migrate-verify-to-executor-contract; D2 of
 *     extract-agent-round-runner); never null
 * @param attemptReader the factory clone's bare-object reader builtin checks evaluate the
 *     attempt commit through; never null
 * @param attemptDelivery the external-check push-precondition seam; never null
 * @param rounds the run's round cell shared by the round source, snapshot, persistence,
 *     workspace and the resume executor, which restores an interrupted round into it; never null
 * @param pendingVerification an interrupted verification found at the branch tip on resume, to
 *     be consumed without an agent re-run (FR21); null when none
 * @param diskProbe the run's free-space probe of its container runtime, which the engine's
 *     failed-round gate asks (design D17 as amended 2026-12-04 of harden-verification-integrity);
 *     never null
 * @param attemptClone the factory clone the harvest lands each snapshot in, as the maker of the run's
 *     attempt changes, which the run's assembly builds over {@code rounds} (design D2 as amended
 *     2026-12-04 of harden-verification-integrity); never null
 */
public record SandboxRunPieces(
        RoundEnvironmentSource executorRounds,
        CheckEnvironmentSource checkEnvironments,
        FreshBoxSource freshBoxes,
        GitObjects attemptReader,
        AttemptDelivery attemptDelivery,
        CurrentRound rounds,
        @Nullable PendingVerification pendingVerification,
        RuntimeDiskProbe diskProbe,
        AttemptClone attemptClone) {}
