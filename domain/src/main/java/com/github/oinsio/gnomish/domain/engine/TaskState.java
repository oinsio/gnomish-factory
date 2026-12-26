package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.domain.pipeline.Signal;
import com.github.oinsio.gnomish.domain.pipeline.SignalSource;
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The immutable per-round state of a task: its sealed {@link Position}, the {@code attemptsUsed}
 * quality failures burned in the current stage, and the {@code attempts} history of every round of
 * the current stage, of which {@code attemptsUsed} counts only the quality failures (design D4,
 * FR13). A fresh state is produced for every round; git history keeps the archive (FR14).
 *
 * <p>Transitions build a fresh state and never mutate {@code this}; they append rounds mechanically
 * and neither interpret nor renumber them ({@link #recordPassAndAdvance} and {@link #approved} ask
 * {@link Advancement}).
 *
 * <p>{@code totals} (every recorded round's participant entries folded through {@link UsageFold}, the
 * one fold, which refuses a round with none; FR13, NFR-C1, D5; FR17, D15 of define-executor-contract)
 * and {@code executorVersions} (per executor name, the describe version of the first round that ran
 * it; D11 of define-executor-contract) are written by the round writers and carried unchanged by
 * every lifecycle rewrite — structurally: every rewrite goes through {@link #rewrite}, every round
 * writer through {@link #recorded}, so no transition can drop either.
 *
 * <p>{@code pendingPolls} is the open round's pending polls, one per pending verdict check, each
 * naming its round by attempt and token (D21 of migrate-verify-to-executor-contract). Not an
 * outcome: only {@link #withPendingPolls} sets it; every other writer builds an empty list, so no
 * entry outlives its round ({@link #startOfStage} with nothing to normalize returns {@code this}).
 *
 * <p>{@code consultsUsed}, the stage's recorded arbiter consults that answered — decided or could not
 * decide — which the {@code maxDecisions} wall reads, is raised only by {@link #recordConsultedRound},
 * zeroed only by a move to another stage, and carried by {@link #decided} and {@link #resumed} (FR6, NFR-C1, D12 of
 * add-decision-arbiter). A consult that could not be consulted is not counted: its asking round is
 * recorded by {@link #recordUnburnedRound} (NFR-R2, D14).
 *
 * <p>{@code visit} is the current {@link StageVisit} (design D1 of model-task-run-aggregate): the
 * transitions that open a visit — {@link #atStart} ({@code started}), {@link
 * #recordPassAndAdvance} to a stage ({@code advanced}), {@link #approved} ({@code approved}),
 * {@link #decided} and {@link #resumed} — raise its number by one and name their opening in the
 * same value; every other transition carries it. Each round writer stamps the recorded round with
 * the current visit's number ({@link AttemptRecord#inVisit}, design D2), the pass commit under the
 * visit it closes. Every state records a visit: no constructor fills one in, so a visit number is
 * always positive and every state has the wire form the state mapper writes (design D3; FR4, G6).
 *
 * <p>{@code transitions} is the task's {@link TransitionCounts} (design D6, D7 of
 * add-signal-transitions), owned here: the transitions that open a {@code signalled} visit — {@link
 * #recordSignalledPass} (row 13 of add-signal-transitions) and {@link #signalled} (rows 17, 19 and
 * 22) — raise them in the same value as the position and the visit, so one write records all three
 * (FR6). The transitions of a human act — {@link #humanDecided} (a reply, row 9), {@link #resumed}
 * (a bare return, row 10), {@link #approved} (row 21) and a {@link #signalled} transition a human's
 * signal gives (rows 19, 22) — reset the working counts first; an arbiter's {@link #decided} and
 * every other transition carry them (FR8). The lifetime total is never reset.
 *
 * <p>{@code pendingSignal} is the signal a passing round of a {@code manual} stage gave, held at the
 * stage's gate until the approval follows it (design D12 of add-signal-transitions; FR11). Absent in
 * every other state. No transition here records one yet (task 7.4 of add-signal-transitions); every
 * transition carries it but {@link #approved}, whose commit removes it.
 *
 * <p>Implements FR8, FR13, FR14, NFR-C1 of add-stage-engine; FR13, FR17 of define-executor-contract;
 * FR2, FR20 of migrate-verify-to-executor-contract; FR6, NFR-C1, NFR-R2 of add-decision-arbiter;
 * FR1, FR2, FR7 of model-task-run-aggregate; FR6, FR7, FR8, FR11 of add-signal-transitions.
 *
 * @param position     where the task sits in its pipeline; never null
 * @param visit        the current stage visit; never null
 * @param attemptsUsed quality failures burned in the current stage; never negative
 * @param attempts     every executed round of the current stage, in order; defensively
 *                     copied, unmodifiable, possibly empty
 * @param totals       the usage snapshot of the whole task; never null
 * @param executorVersions the executor version pin; never null (FR13 of define-executor-contract)
 * @param pendingPolls the open round's pending polls; copied, unmodifiable, possibly empty (D21)
 * @param consultsUsed the current stage's recorded arbiter consults that answered; never negative
 * @param transitions the task's transition counts; never null
 * @param pendingSignal the signal recorded at the gate, applied by the approval; empty when none is
 *     recorded
 */
public record TaskState(
        Position position,
        StageVisit visit,
        int attemptsUsed,
        List<AttemptRecord> attempts,
        UsageSnapshot totals,
        ExecutorVersions executorVersions,
        List<PendingPollRecord> pendingPolls,
        int consultsUsed,
        TransitionCounts transitions,
        Optional<PendingSignal> pendingSignal) {

    public TaskState {
        attemptsUsed = requireNonNegative(attemptsUsed, "attemptsUsed");
        attempts = List.copyOf(attempts);
        pendingPolls = List.copyOf(pendingPolls);
        consultsUsed = requireNonNegative(consultsUsed, "consultsUsed");
    }

    /**
     * A state of a task that took no signalled transition, for the specs that build one by hand.
     * Package-private, so no production code outside the engine builds a state that drops its
     * counts: the state mapper, the one other builder, names them (design D16 of
     * add-signal-transitions).
     */
    TaskState(
            Position position,
            StageVisit visit,
            int attemptsUsed,
            List<AttemptRecord> attempts,
            UsageSnapshot totals,
            ExecutorVersions executorVersions,
            List<PendingPollRecord> pendingPolls,
            int consultsUsed) {
        this(
                position,
                visit,
                attemptsUsed,
                attempts,
                totals,
                executorVersions,
                pendingPolls,
                consultsUsed,
                TransitionCounts.none());
    }

    /**
     * A state that records no pending signal, for the specs that build one by hand. Package-private,
     * so no production code outside the engine builds a state that drops its pending signal: the
     * state mapper, the one other builder, names it (design D12, D16 of add-signal-transitions).
     */
    TaskState(
            Position position,
            StageVisit visit,
            int attemptsUsed,
            List<AttemptRecord> attempts,
            UsageSnapshot totals,
            ExecutorVersions executorVersions,
            List<PendingPollRecord> pendingPolls,
            int consultsUsed,
            TransitionCounts transitions) {
        this(
                position,
                visit,
                attemptsUsed,
                attempts,
                totals,
                executorVersions,
                pendingPolls,
                consultsUsed,
                transitions,
                Optional.empty());
    }

    /**
     * This state with the open round's pending polls replaced by {@code polls}, nothing else changed,
     * so a pending commit's state names no outcome (D21). Called by the pending-poll owner, by the
     * state-file reader, and by the engine's resume, which carries the entries it read across {@link
     * #startOfStage} (D22); an entry is judged live by its round token, never by the list's presence.
     */
    public TaskState withPendingPolls(List<PendingPollRecord> polls) {
        return new TaskState(
                position,
                visit,
                attemptsUsed,
                attempts,
                totals,
                executorVersions,
                polls,
                consultsUsed,
                transitions,
                pendingSignal);
    }

    /**
     * The starting state of a new task, at the start position {@link Advancement#start} chooses for
     * {@code definition}, its first stage: nothing burned, recorded or pinned (FR8, FR14), in the
     * task's first visit, opened by the start (row 1; D1, D5 of model-task-run-aggregate).
     *
     * @param definition the pipeline the task runs; never null
     */
    public static TaskState atStart(PipelineDefinition definition) {
        return started(Advancement.start(definition));
    }

    /**
     * The starting state of a manual run that names {@code stageName}, at the start position {@link
     * Advancement#start(PipelineDefinition, String)} chooses: as {@link #atStart(PipelineDefinition)}
     * otherwise (FR8; D5 of model-task-run-aggregate).
     *
     * @param definition the pipeline the task runs; never null
     * @param stageName the stage the run names; must be a stage of {@code definition}
     * @throws IllegalArgumentException if {@code definition} declares no stage of that name
     */
    public static TaskState atStart(PipelineDefinition definition, String stageName) {
        return started(Advancement.start(definition, stageName));
    }

    private static TaskState started(Position.AtStage start) {
        return new TaskState(
                start,
                StageVisit.first(),
                0,
                List.of(),
                UsageSnapshot.EMPTY,
                ExecutorVersions.none(),
                List.of(),
                0,
                TransitionCounts.none(),
                Optional.empty());
    }

    /**
     * Appends {@code round} without burning an attempt, at the current {@code position}: a
     * {@code CannotVerify}, {@code DecisionNeeded} or {@code BudgetExhausted} round, or a pass at a
     * gate (FR13).
     *
     * @param round the executed round to record; never null
     * @param ran the describe versions of the executors that ran the round, pinned on first use; never null
     */
    public TaskState recordUnburnedRound(AttemptRecord round, ExecutorVersions ran) {
        return recorded(position, visit, attemptsUsed, round, ran, consultsUsed, transitions);
    }

    /**
     * {@link #recordUnburnedRound} of an asking round the arbiter answered — decided or could not decide —
     * counting the consult in the same value: the round carrying its usage and the count are true only
     * together (NFR-C1, D12). A consult that could not be consulted spends no budget and is recorded by
     * {@link #recordUnburnedRound} instead (NFR-R2, D14).
     */
    public TaskState recordConsultedRound(AttemptRecord round, ExecutorVersions ran) {
        return recorded(position, visit, attemptsUsed, round, ran, consultsUsed + 1, transitions);
    }

    /**
     * Appends a quality {@code Fail} round and burns one attempt, at the current {@code position} (FR13).
     *
     * @param round the failed round to record; never null
     * @param ran the describe versions of the executors that ran the round, pinned on first use; never null
     */
    public TaskState recordQualityFailure(AttemptRecord round, ExecutorVersions ran) {
        return recorded(position, visit, attemptsUsed + 1, round, ran, consultsUsed, transitions);
    }

    /**
     * The state a completed run ends with: this pass commit's state at {@link Position.PipelineEnd},
     * with the history emptied and {@code attemptsUsed}, the consult count and the pending polls
     * zero, because the attempt history covers only the current stage (FR14). The position, the
     * visit, {@code totals} and the version pin are carried (FR13, NFR-C1): completion opens no
     * visit and moves nowhere — the pass transition already recorded the pipeline end (row 3 of
     * model-task-run-aggregate's state table). It takes no position, so no caller hands it one
     * (design D6, D12 of model-task-run-aggregate; FR5, FR6).
     *
     * @return the completed state; never null
     * @throws IllegalStateException when the position is not the pipeline end
     */
    public TaskState completed() {
        if (!(position instanceof Position.PipelineEnd)) {
            throw new IllegalStateException("TaskState.completed: the position is not the pipeline end");
        }
        return rewrite(position, visit, 0, List.of(), 0, transitions);
    }

    /**
     * Returns a new state that appends a <em>passing</em> {@code round} of {@code stage} and, in the
     * same value, moves the position to the one {@link Advancement#positionAfter} chooses for that
     * stage of {@code definition}, with {@code attemptsUsed} reset (FR4 of
     * harden-task-branch-contract): true only together, so a kill after the round's commit never
     * pays for the green stage twice. The round stays in {@code attempts}, where the usage walk reads
     * it; the next stage's first round replaces the list.
     *
     * <p>No caller hands this a position: the transition asks {@link Advancement}, the one chooser of
     * the next position, itself (design D6 of model-task-run-aggregate; FR5, FR6). An {@code auto}
     * stage that is not last moves to the next stage, the last one to the pipeline end, a {@code
     * manual} stage to its gate, never past it (FR1 of make-checkpoint-gate-durable).
     *
     * <p>The round is stamped with the visit it closes. A pass to a stage opens the next visit,
     * {@code advanced} (row 2 of model-task-run-aggregate's state table); a pass to the pipeline end
     * or to the stage's gate opens none (rows 3 and 4), the approval opens the gate's.
     *
     * @param round the passing round to record; never null
     * @param stage the stage that passed; never null
     * @param definition the pipeline the stage is resolved against; never null
     * @param ran the describe versions of the executors that ran the round, pinned on first use; never null
     */
    public TaskState recordPassAndAdvance(
            AttemptRecord round, StageDefinition stage, PipelineDefinition definition, ExecutorVersions ran) {
        var next = Advancement.positionAfter(definition, stage);
        var opened = next instanceof Position.AtStage ? visit.next(VisitOpening.ADVANCED) : visit;
        return recorded(next, opened, 0, round, ran, 0, transitions);
    }

    /**
     * Rows 13 and 14 of add-signal-transitions: a <em>passing</em> {@code round} of the {@code auto}
     * {@code stage} that gave {@code signal}, recorded with what {@link Advancement#positionOn}
     * answers for it, in one value (design D6, D7; FR6, FR7).
     *
     * <ul>
     *   <li>{@link PositionChoice.Chosen} (row 13): the position at the rule's target, a visit opened
     *       {@code signalled} naming the rule and the source {@code stage}, and the counts raised by
     *       one. The round is stamped with the visit it closes, as in {@link #recordPassAndAdvance};
     *       the attempt counter and the consult count start over at the target.
     *   <li>{@link PositionChoice.Refused} (row 14): the round is recorded as {@link
     *       #recordUnburnedRound} records it, and the position, the visit and the counts are held.
     *       The transition-stopped escalation that parks the task is raised by the engine (tasks 3.3
     *       and 6.2 of add-signal-transitions).
     * </ul>
     *
     * <p>The round's signal reaches this method from the engine in task 6.1. A pass of a {@code
     * manual} stage with a signal records a pending signal at the gate instead (row 15, task 7.4), so
     * it is refused here.
     *
     * @param round the passing round to record; never null
     * @param stage the stage that passed; never null
     * @param signal the signal the round gave; never null
     * @param definition the pipeline the rule and the limits are read from; never null
     * @param ran the describe versions of the executors that ran the round, pinned on first use; never null
     * @throws IllegalArgumentException when no rule of {@code stage} for {@code signal} allows the
     *     source {@code stage} ({@link PositionChoice.NoRule}): the answer is refused as malformed
     *     before it reaches a writer
     * @throws IllegalStateException when {@code stage} is {@code manual}
     */
    public TaskState recordSignalledPass(
            AttemptRecord round,
            StageDefinition stage,
            Signal signal,
            PipelineDefinition definition,
            ExecutorVersions ran) {
        if (stage.advancement() == AdvancementMode.MANUAL) {
            throw new IllegalStateException(
                    "TaskState.recordSignalledPass: a signalled pass of a manual stage waits at its gate");
        }
        return switch (Advancement.positionOn(definition, stage.name(), signal, SignalSource.STAGE, transitions)) {
            case PositionChoice.Chosen chosen -> {
                var opened = visit.signalled(chosen.reason());
                yield recorded(chosen.position(), opened, 0, round, ran, 0, transitions.raised(opened));
            }
            case PositionChoice.Refused ignored -> recordUnburnedRound(round, ran);
            case PositionChoice.NoRule ignored ->
                throw new IllegalArgumentException(
                        "TaskState.recordSignalledPass: no rule of the stage allows the stage to give the signal");
        };
    }

    /**
     * The transition counts a signal of {@code source} is judged against and raised from: after the
     * reset of a human act for a human's signal (rows 19, 22 of add-signal-transitions; FR8), as they
     * stand for any other source. {@link TaskRun#handle} hands them to {@link Advancement#positionOn}
     * and {@link #signalled} raises them, so the reset is decided once.
     *
     * @param source who gives the signal; never null
     * @return the working counts for the signal; never null
     */
    TransitionCounts countsFor(SignalSource source) {
        return source == SignalSource.HUMAN ? transitions.reset() : transitions;
    }

    /**
     * The signalled transition of a decision (rows 17, 19 and 22 of add-signal-transitions' state
     * table; design D7): the state moves to the position {@code chosen} names, which {@link
     * Advancement#positionOn} chose, in the next visit, opened {@code signalled} with its {@link
     * EntryReason}, the attempt counter, the history and the consult count started over, and the
     * counts of {@link #countsFor} the reason's source raised by one: a human's signal resets the
     * working counts before the raise, an arbiter's resets nothing (FR8).
     *
     * <p>Package-private: {@link TaskRun#handle} is the one caller (design D7, D17 of
     * model-task-run-aggregate). It rides the decision's own commit.
     *
     * @param chosen the position and the reason {@link Advancement#positionOn} chose; never null
     * @return the state at the rule's target in a signalled visit; never null
     */
    TaskState signalled(PositionChoice.Chosen chosen) {
        var reason = chosen.reason();
        var opened = visit.signalled(reason);
        return rewrite(
                chosen.position(),
                opened,
                0,
                List.of(),
                0,
                countsFor(reason.source()).raised(opened));
    }

    /**
     * The state a <em>resume</em> starts the position's stage from: the rounds whose visit number is
     * the state's (design D2 of model-task-run-aggregate). A round of an earlier visit belongs to the
     * visit that closed — the pass commit records its round under the visit it closes and opens the
     * next (FR4 of harden-task-branch-contract) — so the resumed visit starts without it, at round
     * zero, with the closed visit's counters zeroed: the live advance's normalization for a state
     * read off the branch, idempotent.
     *
     * <p>A state at a gate, {@link Position.AwaitingApproval}, keeps its passing round: the pass to
     * the gate opens no visit, so the round is the current visit's, and a pickup that pauses again
     * carries it; the approval opens the next visit, which starts without it (FR1, FR12 of
     * make-checkpoint-gate-durable).
     *
     * <p>Whether the last round passed is never asked here: the visit each round names decides.
     *
     * <p>Implements FR4, NFR-C1 of harden-task-branch-contract; FR1 of make-checkpoint-gate-durable;
     * FR3, FR4 of model-task-run-aggregate.
     *
     * @return this state with the rounds of closed visits dropped, or {@code this} when it has none;
     *     never null
     */
    public TaskState startOfStage() {
        var current = attempts.stream()
                .filter(round -> round.visit() == visit.number())
                .toList();
        if (current.size() == attempts.size()) {
            return this;
        }
        return rewrite(position, visit, 0, current, 0, transitions);
    }

    /**
     * The decision transition: the state a recorded decision — the arbiter's or, through {@link
     * #humanDecided}, a human's — continues
     * the stage from (rows 7 and 9 of model-task-run-aggregate's state table; D1, D6). The same
     * position, {@code attemptsUsed} back to zero and the attempt history emptied, with the
     * cumulative {@code totals} preserved — the answered stage starts its budget over, it does not
     * restart the task (FR4 of harden-task-branch-contract) — in the next visit, opened {@code
     * decided}. The stage's consult count is carried, not reset, so the decision cap still bounds
     * the restarts (D12 of add-decision-arbiter). The transition counts are carried: an arbiter's
     * decision resets nothing (design D6 of add-signal-transitions).
     *
     * <p>Package-private: {@link TaskRun#handle} is the one caller (design D12, D17 of
     * model-task-run-aggregate). The state rides the decision's own commit, so the decision and the
     * visit it opens land together.
     *
     * <p>Implements FR1, FR6 of model-task-run-aggregate; FR8 of add-signal-transitions.
     *
     * @return the reset state in a new visit; never null
     */
    TaskState decided() {
        return rewrite(position, visit.next(VisitOpening.DECIDED), 0, List.of(), consultsUsed, transitions);
    }

    /**
     * The decision transition of a human's reply (row 9 of model-task-run-aggregate's state table):
     * {@link #decided}, with the working transition counts reset, since a reply is a human act; the
     * lifetime total is kept (design D6; FR8 of add-signal-transitions).
     *
     * <p>Package-private: {@link TaskRun#handle} is the one caller.
     *
     * @return the reset state in a new visit opened {@code decided}; never null
     */
    TaskState humanDecided() {
        return rewrite(position, visit.next(VisitOpening.DECIDED), 0, List.of(), consultsUsed, transitions.reset());
    }

    /**
     * Whether a decision opened the current visit and no round of it has run: the visit's opening is
     * {@code decided} and no recorded round carries the visit's number (design D4 of
     * model-task-run-aggregate). The opening is read from the visit record alone, so a visit a bare
     * return opened ({@code resumed}) answers {@code false} whatever decisions the task records: no
     * rule here infers an opening from the decisions.
     *
     * <p>Implements FR3 of model-task-run-aggregate.
     *
     * @return {@code true} only for a visit opened {@code decided} with no round of it recorded
     */
    public boolean decisionOpenedVisitWithNoRound() {
        return visit.opening() == VisitOpening.DECIDED
                && attempts.stream().noneMatch(round -> round.visit() == visit.number());
    }

    /**
     * Whether the stage's attempt limit is exhausted: the quality failures burned in the current
     * stage have reached {@code limit}, the limit the stage resolves. The one rule of exhaustion,
     * asked on entry to a stage by {@code EnginePreflight} and after a failed round by {@code
     * StageAttemptLoop}, so both raise the same escalation (design D7 of model-task-run-aggregate).
     * The consult cap is another budget and is not judged here.
     *
     * <p>Implements FR5 of add-stage-engine; FR7 of model-task-run-aggregate.
     *
     * @param limit the stage's resolved attempt limit
     * @return {@code true} when {@code attemptsUsed} is at or past {@code limit}
     */
    public boolean attemptsExhausted(int limit) {
        return attemptsUsed >= limit;
    }

    /**
     * The resume transition: the state an escalated task returned with no reply continues the stage
     * from (row 10 of model-task-run-aggregate's state table; D1, D6) — as {@link #decided}, the
     * attempts reset and the consult count carried, in the next visit, opened {@code resumed}. A
     * return of an outcome that is no escalation (an abort retried, a legacy pause past its stage)
     * opens no visit and does not call it (row 14). A bare return is a human act: the working
     * transition counts are reset, the lifetime total kept (design D6; FR8 of add-signal-transitions).
     *
     * <p>Package-private: {@link TaskRun#handle} is the one caller (design D12, D17).
     *
     * <p>Implements FR1, FR6 of model-task-run-aggregate; FR8 of add-signal-transitions.
     *
     * @return the reset state in a new visit; never null
     */
    TaskState resumed() {
        return rewrite(position, visit.next(VisitOpening.RESUMED), 0, List.of(), consultsUsed, transitions.reset());
    }

    /**
     * The approval transition: the state the approval of this gate writes, the position after the {@code manual} stage, via
     * {@link Advancement#afterGate} (the one owner of "what follows a stage"), attempt history
     * untouched — a checkpoint resets nothing (FR3 of make-checkpoint-gate-durable, D2, D7) — in the
     * next visit, opened {@code approved}, at the next stage or at the pipeline end alike (row 11 of
     * model-task-run-aggregate's state table; D1, D6). No caller hands it a position. An approval
     * is a human act: the working transition counts are reset, the lifetime total kept (row 21 of
     * add-signal-transitions; design D6, FR8). The approval commit removes the pending signal (D12,
     * FR11); following it is task 7.4's.
     *
     * <p>Package-private: {@link TaskRun#handle} is the one caller (design D12, D17).
     *
     * <p>Implements FR1, FR6 of model-task-run-aggregate; FR8 of add-signal-transitions.
     *
     * @param definition the pinned pipeline the gate's stage is resolved against; never null
     * @return this state moved past the gate; never null and never itself a gate
     * @throws IllegalStateException when not at a gate, or the gate's stage is not declared
     */
    TaskState approved(PipelineDefinition definition) {
        if (!(position instanceof Position.AwaitingApproval(var gate))) {
            throw new IllegalStateException("TaskState.approved: the position is not a gate");
        }
        var stage = definition.findStage(gate);
        if (stage == null) {
            throw new IllegalStateException("TaskState.approved: the gate's stage is not declared");
        }
        return rewrite(
                Advancement.afterGate(definition, stage),
                visit.next(VisitOpening.APPROVED),
                attemptsUsed,
                attempts,
                consultsUsed,
                transitions.reset(),
                Optional.empty());
    }

    /**
     * A lifecycle rewrite: the carried fields, {@code totals}, the version pin and the pending
     * signal, pass unchanged.
     */
    private TaskState rewrite(
            Position next,
            StageVisit in,
            int used,
            List<AttemptRecord> history,
            int consults,
            TransitionCounts counts) {
        return rewrite(next, in, used, history, consults, counts, pendingSignal);
    }

    /** A lifecycle rewrite that sets the pending signal to {@code pending}, the rest as {@link #rewrite}. */
    private TaskState rewrite(
            Position next,
            StageVisit in,
            int used,
            List<AttemptRecord> history,
            int consults,
            TransitionCounts counts,
            Optional<PendingSignal> pending) {
        return new TaskState(next, in, used, history, totals, executorVersions, List.of(), consults, counts, pending);
    }

    /**
     * A round writer: appends {@code round} stamped with the current visit's number (design D2 of
     * model-task-run-aggregate), folds its usage through {@link UsageFold} and pins the first version
     * per executor; {@code in} is the visit of the state it writes.
     */
    private TaskState recorded(
            Position next,
            StageVisit in,
            int used,
            AttemptRecord round,
            ExecutorVersions ran,
            int consults,
            TransitionCounts counts) {
        var history = new ArrayList<>(attempts);
        history.add(round.inVisit(visit.number()));
        var folded = UsageFold.fold(totals, round);
        return new TaskState(
                next,
                in,
                used,
                history,
                folded,
                executorVersions.pinFirstUse(ran),
                List.of(),
                consults,
                counts,
                pendingSignal);
    }

    /**
     * Fails fast on a negative {@code attemptsUsed} (FR13); a static method, not inline, because PIT's
     * record filter would exempt a guard in the canonical constructor from the mutation gate.
     */
    private static int requireNonNegative(int value, String component) {
        if (value < 0) {
            throw new IllegalArgumentException("TaskState." + component + " must not be negative");
        }
        return value;
    }
}
