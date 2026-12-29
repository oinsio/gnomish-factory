package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.engine.port.Workspace;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;
import java.time.InstantSource;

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
 * RoundOutcome.Judged} goes to {@link VerdictTransition}, the one transition on a verdict: a pass
 * hands the persisted state, which already carries the position the pass leads to, back as {@link
 * StageResult.Passed} (FR8), and a failure is retried with the failed check results of ALL prior
 * attempts fed forward (FR4) until the limit escalates it (FR5). A {@link RoundOutcome.Stopped} goes
 * to {@link DecisionTransition}, the one NeedsDecision transition (FR6; D1 of add-decision-arbiter). A
 * {@link RoundOutcome.Unrecorded} escalates the {@link EscalationReport.CannotExecute} the {@link
 * ExecutorOutcomeClassifier} built, from the entry state with its denials: nothing is recorded,
 * persisted or emitted and no attempt is burned (FR10, NFR-O1; FR1 of
 * fix-denial-attribution-durability). A thrown {@code persist} ends the run as {@link
 * TaskOutcome.Aborted} (FR11, NFR-O1). Every outcome passes the {@link FailedRoundGate} before it
 * routes, so a failure under the free-space condition is never recorded.
 *
 * <p>Implements FR4, FR5, FR6, FR8, FR10, FR11, FR13, NFR-O1 of add-stage-engine; FR4 of
 * harden-task-branch-contract; FR1 of fix-denial-attribution-durability; FR7 of
 * define-executor-contract (FR13: the version pin rides each round writer); FR10 of
 * extract-agent-round-runner; FR15 of harden-verification-integrity; FR5 of add-decision-arbiter.
 */
final class StageAttemptLoop {

    private final RoundExecution roundExecution;
    private final AttemptJournal journal;
    private final InstantSource clock;
    private final FailedRoundGate gate;
    private final VerdictTransition verdicts;
    private final DecisionTransition stops;

    /**
     * Wires the loop from a run's ports: the {@link RoundExecution} that runs each round, the {@link
     * AttemptJournal} that owns per-round persistence and events, the {@link FailedRoundGate} over its
     * free-space probe, and the {@link VerdictTransition} and the {@link DecisionTransition} that route
     * a recorded round. All immutable.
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
        this.gate = new FailedRoundGate(ports.diskProbe());
        this.verdicts = new VerdictTransition(ports, journal, definition);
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
     * @param context the task's identity and decisions as the stage starts; never null
     * @param state the last persisted state this stage resumes from; never null
     * @param workspace the opaque working copy the rounds operate on; never null
     * @param stage the resolved stage these rounds run; never null
     * @return the stage's result — {@link StageResult.Passed} to advance or a {@link
     *     StageResult.Terminal} to return; never null
     */
    StageResult run(TaskContext context, TaskState state, Workspace workspace, StageDefinition stage) {
        var persisted = state;
        while (true) {
            var current = Engine.resumedFrom(persisted);
            var startedAt = clock.instant();
            journal.started(new AttemptKey(
                    context.taskId(), stage.name(), current.attempts().size()));
            var outcome = roundExecution.execute(context, persisted, workspace, stage, startedAt);
            gate.admit(outcome); // FR15 of harden-verification-integrity: before the round is recorded
            switch (outcome) {
                case RoundOutcome.Judged judged -> {
                    var next = verdicts.route(context, current, stage, judged);
                    if (next instanceof VerdictTransition.Next.Resolved(var result)) {
                        return result;
                    }
                    persisted = ((VerdictTransition.Next.Retried) next).state();
                }
                case RoundOutcome.Stopped stopped -> {
                    var next = stops.route(context, current, workspace, stage, stopped);
                    if (next instanceof DecisionTransition.Next.Ended(var ended)) {
                        return new StageResult.Terminal(ended);
                    }
                    // D7 of add-signal-transitions: the decision's position names the stage to go on at.
                    var answered = (DecisionTransition.Next.Answered) next;
                    return new StageResult.Passed(answered.state(), answered.context());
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
}
