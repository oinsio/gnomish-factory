package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.engine.port.PendingTurn;
import com.github.oinsio.gnomish.domain.pipeline.SignalSource;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.time.Duration;
import org.jspecify.annotations.Nullable;

/**
 * The twelve sealed events the engine emits synchronously as a run progresses — the
 * "Events at a glance" stream (design D7). Two run-level bookends,
 * {@link RunStarted} and {@link TaskFinished}, frame every run: they fire even for a
 * position already at {@code PipelineEnd} (an immediate completion) or a pre-flight
 * {@code PipelineMismatch}, so a run has no single {@code (stage, attempt)}. They
 * therefore carry {@code taskId} plus the richer payload the table fixes
 * ({@link Position}/{@link TaskOutcome}), which a bare {@link AttemptKey} — whose
 * {@code stage} is non-blank — cannot represent. The seven per-attempt/per-check
 * events carry the full {@code AttemptKey}; two of them, {@link PendingPolled} and {@link
 * PendingTimedOut}, report a pending wait — a check's (NFR-O1, UX1 of
 * migrate-verify-to-executor-contract) or a {@code transform} round's (NFR-O2 of
 * extract-agent-round-runner) — so the engine's observability of a wait crosses the
 * listener port like every other event rather than a logger of its own. So does an arbiter
 * consult ({@link ArbiterConsulted}, NFR-O1 of add-decision-arbiter): the engine's timeline line
 * of a consult is written by the listener, not by a logger in the domain (design D17). So are a
 * signalled transition taken ({@link TransitionTaken}) and one a limit refused ({@link
 * TransitionRefused}, NFR-O1 of add-signal-transitions): they carry {@code taskId} and the rule, not
 * an {@link AttemptKey}, since a decision, not a round, may give the signal.
 *
 * <p>Every variant exposes {@link #taskId()} so a consumer can filter the whole
 * stream by task; key-carrying variants delegate to {@code key.taskId()} (UX2, the
 * key logs and telemetry share). The stream suffices to reconstruct a status view —
 * position, attempt, per-check results, aggregate metrics (NFR-O2). Inert values.
 *
 * <p>Implements FR12 of add-stage-engine; NFR-O1, UX1 of migrate-verify-to-executor-contract; NFR-O2,
 * UX3 of extract-agent-round-runner; NFR-O1 of add-decision-arbiter; NFR-O1 of add-signal-transitions.
 */
public sealed interface EngineEvent
        permits EngineEvent.RunStarted,
                EngineEvent.AttemptStarted,
                EngineEvent.ExecutionFinished,
                EngineEvent.CheckStarted,
                EngineEvent.PendingPolled,
                EngineEvent.PendingTimedOut,
                EngineEvent.CheckFinished,
                EngineEvent.AttemptFinished,
                EngineEvent.ArbiterConsulted,
                EngineEvent.TransitionTaken,
                EngineEvent.TransitionRefused,
                EngineEvent.TaskFinished {

    /**
     * The task this event belongs to, shared by every variant so a consumer can
     * filter the stream by task (UX2). Key-carrying variants delegate to
     * {@code key.taskId()}.
     *
     * <p>Implements FR12 of add-stage-engine.
     *
     * @return the run-correlating task id; never blank
     */
    String taskId();

    /**
     * A run started: the resolved {@link Position}, the {@code attemptsUsed} count
     * already burned in the current stage, and the task's usage {@code totals} the run
     * starts from — the baseline a pickup's usage is the difference from (design D2 of
     * fix-untruthful-operator-reports). A run-level bookend that fires for every
     * run, including a position at {@code PipelineEnd} or a pre-flight mismatch (D7),
     * so it carries {@code taskId} rather than an {@link AttemptKey}.
     *
     * <p>Implements FR12 of add-stage-engine; FR5 of fix-untruthful-operator-reports.
     *
     * @param taskId the run-correlating task id; never blank
     * @param position the resolved pipeline position; never null
     * @param attemptsUsed attempts already burned in the current stage; never negative
     * @param totals the task's recorded usage when the run started; {@link UsageSnapshot#EMPTY}
     *     for a task no round has run for; never null
     */
    record RunStarted(String taskId, Position position, int attemptsUsed, UsageSnapshot totals) implements EngineEvent {

        public RunStarted {
            taskId = requireNonBlank(taskId, "taskId");
            attemptsUsed = requireNonNegative(attemptsUsed, "attemptsUsed");
        }

        /**
         * Fails fast on a blank {@code taskId}: a bookend that cannot name its task cannot
         * correlate its run (UX2). An explicit static method, not inline in the compact constructor:
         * PIT's record filter suppresses all mutations inside a record's canonical constructor.
         */
        private static String requireNonBlank(String value, String component) {
            if (value.isBlank()) {
                throw new IllegalArgumentException("EngineEvent.RunStarted." + component + " must not be blank");
            }
            return value;
        }

        /** Fails fast on a negative burn count (FR12); explicit for {@link #requireNonBlank}'s PIT reason. */
        private static int requireNonNegative(int value, String component) {
            if (value < 0) {
                throw new IllegalArgumentException("EngineEvent.RunStarted." + component + " must not be negative");
            }
            return value;
        }
    }

    /**
     * An executor round is about to start. Carries only the {@link AttemptKey} — the
     * start of an attempt has no payload beyond the key (D7 table).
     *
     * <p>Implements FR12 of add-stage-engine.
     *
     * @param key the {@code (taskId, stage, attempt)} correlation key; never null
     */
    record AttemptStarted(AttemptKey key) implements EngineEvent {
        @Override
        public String taskId() {
            return key.taskId();
        }
    }

    /**
     * An executor round finished — every executed round, recorded or not — carrying its usage, the
     * executor that ran it and the status it reached, which the round's log and ledger lines name.
     * The usage is the executor's {@code transform} participant entry, the same entry a recorded
     * round carries in its usage list (FR15 of define-executor-contract) — of a round that went
     * {@code pending}, the entry of the request that ended it, the record carrying one entry per
     * request (NFR-O2 of extract-agent-round-runner). Such a round names the prefix of the key it
     * went pending with, or the one a resume took from its pending record, which the ledger shows as
     * {@code pending key} and {@code resumed key} (UX3 of extract-agent-round-runner).
     * Implements FR12 of add-stage-engine; NFR-O2, UX3, FR15 of define-executor-contract; NFR-O2, UX3
     * of extract-agent-round-runner.
     *
     * @param key the {@code (taskId, stage, attempt)} correlation key; never null
     * @param usage the executor's participant entry for the round; never null
     * @param executor the executor that ran the round; never null
     * @param status the round's status; a thrown failure is {@code failed/infrastructure}; never null
     * @param pendingKey the prefix of the key this run's {@code start} went pending with; null when
     *     the round never went pending on this run
     * @param resumedKey the prefix of the key a resume took from the round's pending record; null
     *     otherwise
     */
    record ExecutionFinished(
            AttemptKey key,
            ParticipantUsage usage,
            RoundExecutor executor,
            ExecutionResult.Status status,
            @Nullable UntrustedText pendingKey,
            @Nullable UntrustedText resumedKey)
            implements EngineEvent {

        /**
         * A round that never went pending: no key to show.
         *
         * @param key the correlation key; never null
         * @param usage the executor's participant entry; never null
         * @param executor the executor that ran the round; never null
         * @param status the round's status; never null
         */
        public ExecutionFinished(
                AttemptKey key, ParticipantUsage usage, RoundExecutor executor, ExecutionResult.Status status) {
            this(key, usage, executor, status, null, null);
        }

        @Override
        public String taskId() {
            return key.taskId();
        }
    }

    /**
     * A verify check is about to run, named by its {@link CheckRef}.
     *
     * <p>Implements FR12 of add-stage-engine.
     *
     * @param key the {@code (taskId, stage, attempt)} correlation key; never null
     * @param check the identity of the check about to run; never null
     */
    record CheckStarted(AttemptKey key, CheckRef check) implements EngineEvent {
        @Override
        public String taskId() {
            return key.taskId();
        }
    }

    /**
     * A pending check or {@code transform} round is about to be polled (NFR-O1 of
     * migrate-verify-to-executor-contract; NFR-O2 of extract-agent-round-runner): one event per
     * {@code poll} of its wait, emitted by {@link PendingPoll} before the poll is made.
     * The key is shown only as its prefix ({@link PendingKeyPrefix}), never whole: the event is
     * observability, and the whole key lives in the round's pending record.
     *
     * <p>Implements NFR-O1 of migrate-verify-to-executor-contract; NFR-O2 of extract-agent-round-runner.
     *
     * @param key the {@code (taskId, stage, attempt)} correlation key; never null
     * @param subject what is polled: a check by its identity, or the round; never null
     * @param executor the executor the check or the stage named; never blank
     * @param keyPrefix the shown prefix of the polled key, in the family of its source; never null
     * @param turn whether the key was this run's or read from the pending record; never null
     * @param elapsed the time since the entry's {@code since}; never null
     * @param remaining the time left to the wait's deadline; never null
     */
    record PendingPolled(
            AttemptKey key,
            PendingSubject subject,
            String executor,
            UntrustedText keyPrefix,
            PendingTurn.Origin turn,
            Duration elapsed,
            Duration remaining)
            implements EngineEvent {
        @Override
        public String taskId() {
            return key.taskId();
        }
    }

    /**
     * A pending wait reached its deadline (NFR-O1, UX1 of migrate-verify-to-executor-contract), emitted
     * by {@link PendingPoll} before the check's {@link CheckFinished} or the round's {@link
     * ExecutionFinished}: the failure the engine resolved the wait to, whose details for an {@code
     * scm-status} check name every expected context still absent; a round's names the pending
     * ceiling (NFR-O2 of extract-agent-round-runner).
     *
     * <p>Implements NFR-O1, UX1 of migrate-verify-to-executor-contract; NFR-O2 of
     * extract-agent-round-runner.
     *
     * @param key the {@code (taskId, stage, attempt)} correlation key; never null
     * @param subject what timed out: a check by its identity, or the round; never null
     * @param executor the executor the check or the stage named; never blank
     * @param keyPrefix the shown prefix of the last key the wait polled; never null
     * @param elapsed the time since the entry's {@code since}; never null
     * @param failure the failure the engine resolved the wait to; never null
     */
    record PendingTimedOut(
            AttemptKey key,
            PendingSubject subject,
            String executor,
            UntrustedText keyPrefix,
            Duration elapsed,
            ExecutionResult.Failed failure)
            implements EngineEvent {
        @Override
        public String taskId() {
            return key.taskId();
        }
    }

    /**
     * A verify check finished, carrying its {@link CheckResult} — which already bundles
     * the {@code checkRef}, {@code verdict} and {@code duration} the D7 table names, so
     * the existing type is reused rather than repeating three loose fields.
     *
     * <p>Implements FR12 of add-stage-engine; NFR-O1, UX3 of migrate-verify-to-executor-contract.
     *
     * @param key the {@code (taskId, stage, attempt)} correlation key; never null
     * @param result the check's checkRef + verdict + duration; never null
     * @param outcome what an executor check's rounds came to; null for a judge check
     */
    record CheckFinished(
            AttemptKey key, CheckResult result, @Nullable CheckOutcome outcome) implements EngineEvent {
        @Override
        public String taskId() {
            return key.taskId();
        }
    }

    /**
     * An attempt finished, carrying the new {@link TaskState} and the round's raw
     * {@link ToolTrace}. The "round result" the D7 table names is the last element of
     * {@code newState.attempts()} — it is not duplicated as a separate field.
     *
     * <p>Implements FR12 of add-stage-engine.
     *
     * @param key the {@code (taskId, stage, attempt)} correlation key; never null
     * @param newState the state after this attempt, its last {@code attempts} entry
     *     being the round result; never null
     * @param trace the round's raw tool trace; never null
     */
    record AttemptFinished(AttemptKey key, TaskState newState, ToolTrace trace) implements EngineEvent {
        @Override
        public String taskId() {
            return key.taskId();
        }
    }

    /**
     * An arbiter was consulted about a round's decision request (NFR-O1 of add-decision-arbiter;
     * design D17 as amended at task 8.3): emitted by {@link DecisionTransition} on the live path
     * only, once the consult's outcome is recorded on the asking round's stop and before that round
     * is committed — so a consult whose commit then fails is still on the timeline, and a recovery
     * that acts on a recorded consult, consulting nothing, emits none. A request no arbiter is asked
     * about (no arbiter, a spent cap) is no consult and emits none either.
     *
     * <p>Implements NFR-O1 of add-decision-arbiter.
     *
     * @param key the asking round's {@code (taskId, stage, attempt)} correlation key; never null
     * @param consult the consult as the asking round records it: author, scope, instant and
     *     outcome; never null
     * @param question the gnome's question the arbiter was asked; never null
     */
    record ArbiterConsulted(AttemptKey key, RecordedConsult consult, UntrustedText question) implements EngineEvent {
        @Override
        public String taskId() {
            return key.taskId();
        }
    }

    /**
     * A signalled transition was taken (NFR-O1 of add-signal-transitions): the task moved by {@code
     * reason}'s rule to {@code target}, in the visit numbered {@code visit} that the transition
     * opened. Built by {@link TransitionEvents#taken} from the state the write landed, and emitted
     * once, after the write that records the transition; a pickup that continues from a recorded
     * transition takes none and emits none.
     *
     * <p>Implements NFR-O1 of add-signal-transitions.
     *
     * @param taskId the task that moved; never blank
     * @param reason the rule followed and who gave the signal; never null
     * @param target the stage the rule moved the task to; never blank
     * @param visit the number of the visit the transition opened; positive
     */
    record TransitionTaken(String taskId, EntryReason reason, String target, int visit) implements EngineEvent {}

    /**
     * A signalled transition was refused because one more would exceed a limit (NFR-O1 of
     * add-signal-transitions): {@code refused} names the rule, which limit and its resolved value;
     * {@code source} who gave the signal. Emitted once, where the refusal is first decided on the
     * live path; a pickup that re-raises the stop from the record emits none.
     *
     * <p>Implements NFR-O1 of add-signal-transitions.
     *
     * @param taskId the task the transition was refused for; never blank
     * @param refused the refused rule, the limit and its value; never null
     * @param source who gave the signal; never null
     */
    record TransitionRefused(String taskId, PositionChoice.Refused refused, SignalSource source)
            implements EngineEvent {}

    /**
     * The run terminated, carrying its terminal {@link TaskOutcome}. A run-level
     * bookend that fires for every run — including pre-flight escalations that never
     * reached a stage (D7) — so it carries {@code taskId} rather than an
     * {@link AttemptKey}.
     *
     * <p>Implements FR12 of add-stage-engine.
     *
     * @param taskId the run-correlating task id; never blank
     * @param outcome the terminal outcome of the run; never null
     */
    record TaskFinished(String taskId, TaskOutcome outcome) implements EngineEvent {

        public TaskFinished {
            taskId = requireNonBlank(taskId, "taskId");
        }

        /**
         * Fails fast on a blank {@code taskId}: a bookend that cannot name its task
         * cannot correlate its run (UX2). Explicit static method for the same PIT
         * mutation-gate reason as {@link RunStarted#requireNonBlank}.
         */
        private static String requireNonBlank(String value, String component) {
            if (value.isBlank()) {
                throw new IllegalArgumentException("EngineEvent.TaskFinished." + component + " must not be blank");
            }
            return value;
        }
    }
}
