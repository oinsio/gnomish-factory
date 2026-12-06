package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.engine.port.DecisionRound;
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor;
import com.github.oinsio.gnomish.domain.engine.port.Workspace;
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The engine's one NeedsDecision transition (design D1 of add-decision-arbiter): the routing of a
 * {@link RoundOutcome.Stopped} round, which {@link StageAttemptLoop} hands here whole. A round that
 * stopped on a {@link Stop.DecisionNeeded} of a stage that declares a {@code decisions} section is
 * first put to the stage's arbiter through the {@link DecisionRound} port; every other stop, and a
 * stage with no arbiter, routes exactly as before the arbiter existed.
 *
 * <p>The sequence: the consult; the asking round recorded unburned, its usage list carrying the
 * consult's {@code decision} participant beside its own entries, so the one fold of the round's usage
 * ({@link TaskState#recordUnburnedRound}) counts it (D10) — which is why the consult precedes the
 * round's record; the round committed through the {@link AttemptJournal}; then, for a {@link
 * ConsultOutcome.Decided} consult, the decision built by the one {@link DecisionBuilder} and landed
 * with the stage's attempt-counter reset through {@link DecisionRound#record}, the task's one decision
 * append (D7, D12), after which the stage continues from the reset state with the decision in the
 * context the next round is briefed from. A consult that could not decide — or could not be consulted
 * at all, an infrastructure failure the retry policy of task 4.3 will take over — escalates the
 * request as before, the consult in the report's history (FR6).
 *
 * <p>The consult budget is an engine wall (NFR-C1, D12): a stage whose state already records {@code
 * maxDecisions} consults is not consulted again — the asking round is recorded and the request
 * escalates with {@link DecisionCapReached}. Each consult is counted by {@link
 * TaskState#recordConsultedRound} in the state its asking round commits, whatever it answered, so a
 * recorded consult is what spends the budget and the decision's reset state carries the count.
 *
 * <p>A consult that throws is a consult that could not be consulted: the round that asked is still
 * recorded, and the escalation carries the failure. A decision append that throws ends the run as
 * {@link TaskOutcome.Aborted}, as a thrown round persist does: no round may consume a decision the
 * branch does not record (NFR-R1).
 *
 * <p>Implements FR4, FR5, FR6, NFR-C1, NFR-O1 of add-decision-arbiter; FR6 of add-stage-engine.
 */
final class DecisionTransition {

    private static final Logger log = LoggerFactory.getLogger(DecisionTransition.class);

    private final DecisionRound arbiter;
    private final AttemptJournal journal;
    private final DescribedExecutors described;
    private final InstantSource clock;

    /**
     * @param ports the run's collaborators: the decision-round port, the described executors and the
     *     clock; never null
     * @param journal the run's round journal the asking round is committed through; never null
     */
    DecisionTransition(EnginePorts ports, AttemptJournal journal) {
        this.arbiter = ports.decisionRound();
        this.journal = journal;
        this.described = ports.describedExecutors();
        this.clock = ports.time().clock();
    }

    /** Where a stopped round leads: the stage ends with an outcome, or continues answered. */
    sealed interface Next {

        /**
         * The stage ended: an escalation or an abort.
         *
         * @param outcome the run-ending outcome; never null
         */
        record Ended(TaskOutcome outcome) implements Next {}

        /**
         * The arbiter decided and the decision is durable: the stage continues.
         *
         * @param context the task context with the decision appended; never null
         * @param state the reset state the decision was recorded with; never null
         */
        record Answered(TaskContext context, TaskState state) implements Next {}
    }

    /**
     * Routes one stopped round (the class javadoc's sequence).
     *
     * @param context the task context the round ran in; never null
     * @param current the state the round is recorded onto; never null
     * @param workspace the working copy the round ran in; never null
     * @param stage the stage the round ran; never null
     * @param stopped the stopped round; never null
     * @return where the round leads; never null
     */
    Next route(
            TaskContext context,
            TaskState current,
            Workspace workspace,
            StageDefinition stage,
            RoundOutcome.Stopped stopped) {
        var decisions = stage.decisions();
        if (decisions == null || !(stopped.record().stop() instanceof Stop.DecisionNeeded request)) {
            return escalated(
                    context,
                    current,
                    stage,
                    stopped,
                    StopEscalation.of(stopped.record().stop()).orElseThrow());
        }
        var author = described.executorOf(decisions).name();
        if (current.consultsUsed() >= decisions.maxDecisions()) {
            var cap = DecisionCapReached.of(decisions.maxDecisions(), context.decisions(), stage.name(), author);
            return escalated(
                    context,
                    current,
                    stage,
                    stopped,
                    new EscalationReport.DecisionNeeded(request.question(), request.options(), List.of(), cap));
        }
        var outcome = consult(
                new StageExecutor.Request(
                        context, stage, workspace, stopped.key().attempt(), List.of()),
                request);
        var newState = current.recordConsultedRound(
                withParticipant(stopped.record(), Participants.decision(author, outcome.usage())),
                described.ranBy(stage));
        var aborted = journal.commit(context.taskId(), newState, stopped.key(), stopped.trace());
        if (aborted != null) {
            return new Next.Ended(aborted);
        }
        var asked = new EscalationReport.DecisionNeeded(request.question(), request.options(), List.of(outcome));
        if (!(outcome instanceof ConsultOutcome.Decided decided)) {
            return new Next.Ended(new TaskOutcome.Escalated(newState, asked));
        }
        var decision = DecisionBuilder.consulted(stage.name(), asked, decided, author, clock.instant());
        var reset = newState.resetAttempts();
        try {
            arbiter.record(context.taskId(), decision, reset);
        } catch (RuntimeException ex) {
            log.error(
                    OperatorEvent.DECISION_RECORD_FAILED.head() + "recording the arbiter's decision failed for {}",
                    stopped.key(),
                    ex);
            return new Next.Ended(new TaskOutcome.Aborted(newState, stopped.key(), StackTraces.render(ex)));
        }
        return new Next.Answered(answered(context, decision), reset);
    }

    /** The round recorded unburned and committed, then {@code report} escalated — as before the arbiter. */
    private Next escalated(
            TaskContext context,
            TaskState current,
            StageDefinition stage,
            RoundOutcome.Stopped stopped,
            EscalationReport report) {
        var newState = current.recordUnburnedRound(stopped.record(), described.ranBy(stage));
        var aborted = journal.commit(context.taskId(), newState, stopped.key(), stopped.trace());
        return new Next.Ended(aborted != null ? aborted : new TaskOutcome.Escalated(newState, report));
    }

    /** One consult; a throw is a consult that could not be consulted, its stack the reason (NFR-R2). */
    private ConsultOutcome consult(StageExecutor.Request round, Stop.DecisionNeeded request) {
        try {
            return arbiter.consult(round, request);
        } catch (RuntimeException ex) {
            return new ConsultOutcome.CannotConsult(StackTraces.render(ex), ExecutorUsage.none());
        }
    }

    /** {@code round} with {@code participant} after its own entries, every other field as recorded. */
    private static AttemptRecord withParticipant(AttemptRecord round, ParticipantUsage participant) {
        var usage = new ArrayList<>(round.usage());
        usage.add(participant);
        return new AttemptRecord(
                round.taskId(),
                round.stage(),
                round.roundToken(),
                round.round(),
                round.result(),
                round.startedAt(),
                round.checkResults(),
                usage,
                round.denials(),
                round.stop());
    }

    /** {@code context} with {@code decision} appended to its chronological decisions. */
    private static TaskContext answered(TaskContext context, Decision decision) {
        var decisions = new ArrayList<>(context.decisions());
        decisions.add(decision);
        return new TaskContext(context.taskId(), context.title(), context.body(), decisions);
    }
}
