package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.engine.port.AttemptDelivery;
import com.github.oinsio.gnomish.domain.engine.port.AttemptPersistence;
import com.github.oinsio.gnomish.domain.engine.port.DecisionRound;
import com.github.oinsio.gnomish.domain.engine.port.EngineEventListener;
import com.github.oinsio.gnomish.domain.engine.port.RoundGate;
import com.github.oinsio.gnomish.domain.engine.port.RoundIdentity;
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskProbe;
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor;
import com.github.oinsio.gnomish.domain.engine.port.VerifyChainEnd;
import com.github.oinsio.gnomish.domain.engine.time.TimeEquipment;

/**
 * The bundle of collaborators the engine drives instead of touching the outside
 * world — the {@code ports} argument of {@link Engine#run} (design D1). Grouping the
 * ports into one value keeps the entry-point signature small and lets a caller wire a
 * factory once and reuse it across runs; the engine reads each field but never stores
 * it in shared state, so the same {@code EnginePorts} can back concurrent runs (NFR-R1).
 *
 * <p>One execution port does the real work — {@link StageExecutor} runs a stage round and every
 * check's rounds, a judge's included (D18 of migrate-verify-to-executor-contract; D2 of
 * extract-agent-round-runner); {@link DecisionRound} maps the arbiter's consult over the same runner
 * (D2 of add-decision-arbiter). The rest are cross-cutting seams: the listener (D7), the persistence
 * (D7), the {@link TimeEquipment} (D8; D20 of supervise-daemon-loops-and-embed-dashboard), the push
 * precondition of a polled check (FR21 of add-sandbox-core), the round identity (FR14, FR21 of
 * define-executor-contract) and the round port asked before every executor start (D18 of
 * add-subscription-limit-gate).
 *
 * <p>An inert record: it holds the collaborators and enforces no rule beyond the
 * non-null-by-default contract of the {@code @NullMarked} package. Compared by content.
 *
 * <p>Implements FR1 of add-stage-engine; FR21 of add-sandbox-core; FR17 of
 * supervise-daemon-loops-and-embed-dashboard (the instant-source environment port); FR22 of
 * supervise-daemon-loops-and-embed-dashboard (the time equipment as the environment ports); M3 of
 * extract-agent-round-runner (one executor port); FR10 of extract-agent-round-runner (the pending bounds);
 * FR15 of harden-verification-integrity (the free-space probe); FR4 of add-decision-arbiter (the
 * decision-round port); FR8, FR10 of add-subscription-limit-gate (the round port).
 *
 * @param executor the port that runs one round of a stage's work; never null
 * @param listener the observer the engine emits its event stream to; never null
 * @param persistence the port that durably records each executed round; never null
 * @param time the environment ports: the instant source for timestamps and poll deadlines and the
 *     sleep seam the poll loop waits on, as one value; never null
 * @param attemptDelivery the external-check push-precondition seam; never null
 * @param describedExecutors what the describe preflight obtained for this run (FR13, D11 of
 *     define-executor-contract); {@link DescribedExecutors#none()} only with no preflight; never null
 * @param roundIdentity where the engine takes each recorded round's token; no constructor defaults it
 *     (D13 of define-executor-contract); never null
 * @param pendingBounds the interval and ceiling of a pending round's wait (D11 of
 *     extract-agent-round-runner); never null
 * @param chainEnd the receiver of the report that an attempt's verify chain ended (D11 of
 *     harden-verification-integrity); never null
 * @param diskProbe the free-space probe the attempt loop asks once a round failed, before it is
 *     recorded (D17 as amended 2026-12-04, FR15 of harden-verification-integrity); never null
 * @param decisionRound the port the stage's arbiter is consulted through, or {@link
 *     DecisionRound#none()} for a run with no arbiter (D2 of add-decision-arbiter); never null
 * @param roundGate the round port asked before an executor starts and told at the round's final
 *     result, or {@link RoundGate#none()} for a run that consults no condition (D18 of
 *     add-subscription-limit-gate); never null
 */
public record EnginePorts(
        StageExecutor executor,
        EngineEventListener listener,
        AttemptPersistence persistence,
        TimeEquipment time,
        AttemptDelivery attemptDelivery,
        DescribedExecutors describedExecutors,
        RoundIdentity roundIdentity,
        PendingBounds pendingBounds,
        VerifyChainEnd chainEnd,
        RuntimeDiskProbe diskProbe,
        DecisionRound decisionRound,
        RoundGate roundGate) {

    /** The ports whose rounds consult no condition, {@link RoundGate#none()} (a Local Default, D18). */
    public EnginePorts(
            StageExecutor executor,
            EngineEventListener listener,
            AttemptPersistence persistence,
            TimeEquipment time,
            AttemptDelivery attemptDelivery,
            DescribedExecutors describedExecutors,
            RoundIdentity roundIdentity,
            PendingBounds pendingBounds,
            VerifyChainEnd chainEnd,
            RuntimeDiskProbe diskProbe,
            DecisionRound decisionRound) {
        this(
                executor,
                listener,
                persistence,
                time,
                attemptDelivery,
                describedExecutors,
                roundIdentity,
                pendingBounds,
                chainEnd,
                diskProbe,
                decisionRound,
                RoundGate.none());
    }

    /** The ports with no arbiter, {@link DecisionRound#none()} (a Local Default, D2 of add-decision-arbiter). */
    public EnginePorts(
            StageExecutor executor,
            EngineEventListener listener,
            AttemptPersistence persistence,
            TimeEquipment time,
            AttemptDelivery attemptDelivery,
            DescribedExecutors describedExecutors,
            RoundIdentity roundIdentity,
            PendingBounds pendingBounds,
            VerifyChainEnd chainEnd,
            RuntimeDiskProbe diskProbe) {
        this(
                executor,
                listener,
                persistence,
                time,
                attemptDelivery,
                describedExecutors,
                roundIdentity,
                pendingBounds,
                chainEnd,
                diskProbe,
                DecisionRound.none());
    }

    /**
     * The ports of an engine whose checks and rounds run on no box: {@link VerifyChainEnd#unscoped()}
     * and {@link RuntimeDiskProbe#noRuntime()} (Local Defaults).
     */
    public EnginePorts(
            StageExecutor executor,
            EngineEventListener listener,
            AttemptPersistence persistence,
            TimeEquipment time,
            AttemptDelivery attemptDelivery,
            DescribedExecutors describedExecutors,
            RoundIdentity roundIdentity,
            PendingBounds pendingBounds) {
        this(
                executor,
                listener,
                persistence,
                time,
                attemptDelivery,
                describedExecutors,
                roundIdentity,
                pendingBounds,
                VerifyChainEnd.unscoped(),
                RuntimeDiskProbe.noRuntime());
    }

    /** As above, with the factory's own pending bounds, {@link PendingBounds#DEFAULTS} (a Local Default). */
    public EnginePorts(
            StageExecutor executor,
            EngineEventListener listener,
            AttemptPersistence persistence,
            TimeEquipment time,
            AttemptDelivery attemptDelivery,
            DescribedExecutors describedExecutors,
            RoundIdentity roundIdentity) {
        this(
                executor,
                listener,
                persistence,
                time,
                attemptDelivery,
                describedExecutors,
                roundIdentity,
                PendingBounds.DEFAULTS,
                VerifyChainEnd.unscoped(),
                RuntimeDiskProbe.noRuntime());
    }

    /**
     * The dominant construction, the in-place shape: no push precondition, {@link
     * AttemptDelivery#assumedDelivered()} (FR21 of add-sandbox-core), and no executor described,
     * {@link DescribedExecutors#none()}. The round identity is never defaulted.
     */
    public EnginePorts(
            StageExecutor executor,
            EngineEventListener listener,
            AttemptPersistence persistence,
            TimeEquipment time,
            RoundIdentity roundIdentity) {
        this(
                executor,
                listener,
                persistence,
                time,
                AttemptDelivery.assumedDelivered(),
                DescribedExecutors.none(),
                roundIdentity);
    }
}
