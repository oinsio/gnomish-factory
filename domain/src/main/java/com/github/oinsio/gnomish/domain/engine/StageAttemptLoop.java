package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.engine.port.Workspace;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;
import java.time.InstantSource;
import org.jspecify.annotations.Nullable;

/**
 * The per-stage attempt loop the {@link Engine} delegates to once pre-flight clears the run
 * to execute: it drives one round at a time through {@link RoundExecution}, then routes the
 * round's sealed {@link RoundOutcome}, delegating the round's persistence and events
 * to the {@link AttemptJournal} (design D4, D7; the "Per-round port choreography" diagram).
 * Each round is emitted as {@link EngineEvent.AttemptStarted}, executed, recorded into a new
 * {@link TaskState}, persisted synchronously, then emitted as {@link EngineEvent.AttemptFinished}
 * — persist strictly before the finish event and any next attempt (FR11). The loop reads {@code
 * clock.instant()} once as the round begins and threads it onto the round's {@link
 * AttemptRecord#startedAt()} (FR15 of add-manual-run, design D11). One instance per run, holding only
 * immutable collaborators (NFR-R1). A {@code transform} round's {@code pending} from an executor
 * declaring {@code poll} is handed to {@link PendingPoll} inside the round, so only its terminal
 * answer is routed (design D11 of extract-agent-round-runner).
 *
 * <p>A round's outcome routes through a single exhaustive switch (design D4). A {@link
 * RoundOutcome.Judged} routes on its verdict — from the verify chain, or the {@link Verdict.Fail}
 * of an executor-reported {@code failed/quality} round (FR7 of define-executor-contract): a
 * {@link Verdict.Fail} burns an attempt and escalates {@link EscalationReport.AttemptsExhausted}
 * at the stage's resolved limit (FR5), otherwise retries with the failed check results of ALL
 * prior attempts fed forward (FR4); a {@link Verdict.CannotVerify} records the round unburned and
 * escalates {@link EscalationReport.CannotVerify} (FR4, FR13); a {@link Verdict.Pass} hands the
 * persisted state back as {@link StageResult.Passed} (FR8). A {@link RoundOutcome.Stopped} goes to
 * {@link DecisionTransition}, the one NeedsDecision transition (FR6; D1 of add-decision-arbiter). A
 * {@link RoundOutcome.Unrecorded} escalates the {@link EscalationReport.CannotExecute} the {@link
 * ExecutorOutcomeClassifier} built, from the entry state with its denials: nothing is recorded,
 * persisted or emitted and no attempt is burned (FR10, NFR-O1; FR1 of
 * fix-denial-attribution-durability). A thrown {@code persist} ends the run as {@link
 * TaskOutcome.Aborted} (FR11, NFR-O1). A passing round's persisted state already carries the
 * advanced position (FR4 of harden-task-branch-contract). Every outcome passes the {@link
 * FailedRoundGate} before it routes, so a failure under the free-space condition is never recorded.
 * <p>Implements FR4, FR5, FR6, FR8, FR10, FR11, FR13, NFR-O1 of add-stage-engine; FR4 of
 * harden-task-branch-contract; FR1 of fix-denial-attribution-durability; FR7 of
 * define-executor-contract (FR13: the version pin rides each round writer); FR10 of
 * extract-agent-round-runner; FR15 of harden-verification-integrity; FR5 of add-decision-arbiter.
 */
final class StageAttemptLoop {

    private final RoundExecution roundExecution;
    private final AttemptJournal journal;
    private final InstantSource clock;
    private final PipelineDefinition definition;
    private final DescribedExecutors described;
    private final FailedRoundGate gate;
    private final DecisionTransition stops;

    /**
     * Wires the loop from a run's ports: the {@link RoundExecution} that runs each round, the {@link
     * AttemptJournal} that owns per-round persistence and events, the run's {@link
     * DescribedExecutors} every round writer pins from (FR13 of define-executor-contract), the {@link
     * FailedRoundGate} over its free-space probe and the {@link DecisionTransition}. All immutable.
     *
     * @param ports the run's collaborators; never null
     * @param verifyOrchestrator the verify chain the round's checks run through; never null
     * @param poll the engine's one owner of pending work a {@code transform} round's {@code pending}
     *     is handed to (design D11 of extract-agent-round-runner); never null
     * @param definition the pipeline a passing round advances along, so the advanced position rides
     *     that round's own commit (FR4 of harden-task-branch-contract)
     */
    StageAttemptLoop(
            EnginePorts ports, VerifyOrchestrator verifyOrchestrator, PendingPoll poll, PipelineDefinition definition) {
        this.roundExecution = new RoundExecution(ports, verifyOrchestrator, poll);
        this.journal = new AttemptJournal(ports.listener(), ports.persistence());
        this.clock = ports.time().clock();
        this.definition = definition;
        this.described = ports.describedExecutors();
        this.gate = new FailedRoundGate(ports.diskProbe());
        this.stops = new DecisionTransition(ports, journal, definition);
    }

    /**
     * Drives {@code stage} from the recorded {@code state} to a {@link StageResult}, one round per
     * iteration: {@link EngineEvent.AttemptStarted}, the round through {@link RoundExecution}, the
     * {@link FailedRoundGate}, then its {@link RoundOutcome} routed as the class javadoc describes;
     * every result but {@code Passed} is a {@link StageResult.Terminal}. A recorded round is committed
     * (persist → AttemptFinished) before it routes; {@code state} is threaded through one local, so
     * the engine is reentrant. Implements FR4, FR5, FR6, FR8, FR10, FR11, FR13 of add-stage-engine;
     * FR1 of fix-denial-attribution-durability; FR15 of harden-verification-integrity.
     *
     * <p>Two views of one state ride each round (D21 item 12 of migrate-verify-to-executor-contract):
     * the last persisted state, which the round's pending writes carry unchanged but for their
     * entries, and its {@link Engine#resumedFrom} view, which numbers and records the round; they
     * differ only on a stage's first round after a pass.
     *
     * @param asked the task's identity and decisions as the stage starts; never null
     * @param state the last persisted state this stage resumes from; never null
     * @param workspace the opaque working copy the rounds operate on; never null
     * @param stage the resolved stage these rounds run; never null
     * @return the stage's result — {@link StageResult.Passed} to advance or a {@link
     *     StageResult.Terminal} to return; never null
     */
    StageResult run(TaskContext asked, TaskState state, Workspace workspace, StageDefinition stage) {
        var persisted = state;
        var context = asked; // a decided consult appends its decision (FR5 of add-decision-arbiter)
        while (true) {
            var current = Engine.resumedFrom(persisted);
            var startedAt = clock.instant();
            journal.started(new AttemptKey(
                    context.taskId(), stage.name(), current.attempts().size()));
            var outcome = roundExecution.execute(context, persisted, workspace, stage, startedAt);
            gate.admit(outcome); // FR15 of harden-verification-integrity: before the round is recorded
            switch (outcome) {
                case RoundOutcome.Judged verified -> {
                    var newState = newState(current, verified, stage);
                    var aborted = journal.commit(context, newState, verified.key(), verified.trace());
                    if (aborted != null) {
                        return new StageResult.Terminal(aborted);
                    }
                    var routed = route(newState, verified, stage, context);
                    if (routed != null) {
                        return routed;
                    }
                    persisted = newState;
                }
                case RoundOutcome.Stopped stopped -> {
                    var next = stops.route(context, current, workspace, stage, stopped);
                    if (next instanceof DecisionTransition.Next.Ended(var ended)) {
                        return new StageResult.Terminal(ended);
                    }
                    context = ((DecisionTransition.Next.Answered) next).context();
                    persisted = ((DecisionTransition.Next.Answered) next).state();
                }
                case RoundOutcome.Unrecorded unrecorded -> {
                    // The round left no record, so its denials ride the classifier's report (FR1 of
                    // fix-denial-attribution-durability); the loop builds no report (FR7).
                    return new StageResult.Terminal(new TaskOutcome.Escalated(
                            current, context, unrecorded.escalation().report()));
                }
            }
        }
    }

    /**
     * Records a {@link RoundOutcome.Judged} round into a new {@link TaskState} (FR13): a {@link
     * Verdict.Fail} burns one attempt, every other verdict records the round unburned.
     */
    private TaskState newState(TaskState state, RoundOutcome.Judged verified, StageDefinition stage) {
        var ran = described.ranBy(stage);
        if (verified.verdict() instanceof Verdict.Fail) {
            return state.recordQualityFailure(verified.record(), ran);
        }
        if (verified.verdict() instanceof Verdict.Pass) {
            // FR4 of harden-task-branch-contract: a pass and the advancement it implies are one
            // transition, so they are one commit. For a manual stage the position recorded is the
            // gate, AwaitingApproval(stage), never past it (FR1 of make-checkpoint-gate-durable). The
            // transition asks Advancement for that position itself (D6 of model-task-run-aggregate).
            return state.recordPassAndAdvance(verified.record(), stage, definition, ran);
        }
        return state.recordUnburnedRound(verified.record(), ran);
    }

    /**
     * Routes a committed {@link RoundOutcome.Judged} round on its verdict, returning
     * the {@link StageResult} it resolves to or {@code null} to retry the stage. A {@link
     * Verdict.Fail} at the resolved limit escalates {@link EscalationReport.AttemptsExhausted} as
     * a {@link StageResult.Terminal} (FR5), otherwise retries (FR4); a {@link Verdict.CannotVerify}
     * escalates (FR4); a {@link Verdict.Pass} hands {@code newState} back to advance (FR8).
     */
    @Nullable
    private static StageResult route(
            TaskState newState, RoundOutcome.Judged verified, StageDefinition stage, TaskContext context) {
        return switch (verified.verdict()) {
            case Verdict.Fail ignored -> exhausted(newState, stage) ? exhaust(newState, context, stage) : null;
            case Verdict.CannotVerify ignored -> escalate(newState, context, verified);
            case Verdict.Pass ignored -> new StageResult.Passed(newState, context);
        };
    }

    /**
     * Escalates a {@link Verdict.CannotVerify} round as a {@link StageResult.Terminal} carrying
     * {@link EscalationReport.CannotVerify} naming the failing check with its reason and details
     * (FR4), built from the round's recorded, persisted {@link Stop} by {@link StopEscalation} — the
     * mapping pre-flight re-escalation reads too (FR6 of make-checkpoint-gate-durable).
     */
    private static StageResult escalate(TaskState newState, TaskContext context, RoundOutcome.Judged verified) {
        return new StageResult.Terminal(new TaskOutcome.Escalated(
                newState, context, StopEscalation.of(verified.record().stop()).orElseThrow()));
    }

    /**
     * True when the just-burned round in {@code newState} reached the stage's attempt limit, by the
     * one rule of {@link TaskState#attemptsExhausted} (FR5; D7 of model-task-run-aggregate).
     */
    private static boolean exhausted(TaskState newState, StageDefinition stage) {
        return newState.attemptsExhausted(stage.limits().attemptLimit());
    }

    /**
     * Escalates the exhausted stage as a {@link StageResult.Terminal} carrying {@link
     * EscalationReport.AttemptsExhausted} with the stage's resolved limit (FR5); {@code newState}
     * already holds every failed round of the stage, so it alone renders the escalation (UX1).
     */
    private static StageResult exhaust(TaskState newState, TaskContext context, StageDefinition stage) {
        var report = new EscalationReport.AttemptsExhausted(stage.limits().attemptLimit());
        return new StageResult.Terminal(new TaskOutcome.Escalated(newState, context, report));
    }
}
