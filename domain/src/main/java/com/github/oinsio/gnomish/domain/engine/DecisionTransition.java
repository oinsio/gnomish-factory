package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.engine.port.DecisionRound;
import com.github.oinsio.gnomish.domain.engine.port.EngineEventListener;
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor;
import com.github.oinsio.gnomish.domain.engine.port.Workspace;
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;
import java.time.InstantSource;
import java.util.List;
import java.util.Optional;

/**
 * The engine's one NeedsDecision transition (design D1 of add-decision-arbiter): the routing of a
 * {@link RoundOutcome.Stopped} round, which {@link StageAttemptLoop} hands here whole, and the
 * resume of such a round found recorded ({@link #resumed}, called by the {@link Engine}'s precheck).
 * A round that stopped on a {@link Stop.DecisionNeeded} of a stage that declares a {@code decisions}
 * section is first put to the stage's arbiter through the {@link DecisionRound} port; every other
 * stop, and a stage with no arbiter, routes exactly as before the arbiter existed.
 *
 * <p>The sequence (D12 as amended 2026-12-07): the consult; the asking round recorded with its
 * {@code decision} participant entry (D10) — so the consult precedes the round's record — and its
 * stop carrying the consult's outcome as a {@link RecordedConsult}, the round, its usage, the verdict
 * and the count landing in one commit through the {@link AttemptJournal}; then everything that
 * follows is built from that record, never from the in-memory outcome, by the one function the
 * recovery shares. A decided consult's decision is built by {@link DecisionBuilder#consulted} and
 * landed with the stage's attempt-counter reset through {@link DecisionRound#record}, the task's one
 * decision append (D7), after which the stage continues with the decision in its context. A consult
 * that could not decide, or could not be consulted at all — a {@link ConsultOutcome.CannotConsult},
 * issued as often as the run's retry owner allows (NFR-R2, D14) — escalates the request, the report
 * raised by {@link StopEscalation#of} with the recorded consult in its history (FR6).
 *
 * <p>The consult budget is an engine wall (NFR-C1, D12): a stage whose state already records {@code
 * maxDecisions} consults is not consulted again — the asking round is recorded and the request
 * escalates with {@link DecisionCapReached}. A consult that answered — decided or could not decide —
 * is counted by {@link TaskState#recordConsultedRound} in the state its asking round commits; one
 * that could not be consulted spends none of it, its round recorded by {@link
 * TaskState#recordUnburnedRound} with its participant entry still attached.
 *
 * <p>A consult that throws is a consult that could not be consulted. A decision append that throws
 * ends the run as {@link TaskOutcome.Aborted}, as a thrown round persist does: no round may consume
 * a decision the branch does not record (NFR-R1); its one operator line is written by {@link
 * RoundFailures#decisionRecordFailed}, so this class holds no logger (ADR 0004, deviation 1). A
 * consult's timeline line leaves as {@link EngineEvent.ArbiterConsulted}, emitted on the live path
 * once the outcome is recorded on the asking round's stop and before the round's commit; {@link
 * #resumed} consults nothing and emits none (NFR-O1, D17 as amended at task 8.3).
 *
 * <p>Implements FR4, FR5, FR6, NFR-C1, NFR-O1, NFR-R1, NFR-R2 of add-decision-arbiter; FR6 of add-stage-engine.
 */
final class DecisionTransition {

    private final DecisionRound arbiter;
    private final EngineEventListener listener;
    private final AttemptJournal journal;
    private final DescribedExecutors described;
    private final InstantSource clock;

    /**
     * @param ports the run's collaborators: the decision-round port, the event listener, the
     *     described executors and the clock; never null
     * @param journal the run's round journal the asking round is committed through; never null
     */
    DecisionTransition(EnginePorts ports, AttemptJournal journal) {
        this.arbiter = ports.decisionRound();
        this.listener = ports.listener();
        this.journal = journal;
        this.described = ports.describedExecutors();
        this.clock = ports.time().clock();
    }

    /** Where a stopped round leads: the stage ends with an outcome, or continues answered. */
    sealed interface Next {

        /** The stage ended with {@code outcome}: an escalation or an abort. */
        record Ended(TaskOutcome outcome) implements Next {}

        /** The decision is durable: the stage continues in {@code context}, from the reset {@code state}. */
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
        var stop = stopped.record().stop();
        if (decisions == null || !(stop instanceof Stop.DecisionNeeded request)) {
            return escalated(
                    context, current, stage, stopped, StopEscalation.of(stop).orElseThrow());
        }
        var cap = capReached(context, current, stage, request);
        if (cap.isPresent()) {
            return escalated(context, current, stage, stopped, cap.get());
        }
        var author = described.executorOf(decisions).name();
        var outcome = consult(
                new StageExecutor.Request(
                        context, stage, workspace, stopped.key().attempt(), List.of()),
                request);
        // D12, D8 as amended 2026-12-07: outcome and scope ride the asking round's stop; what follows reads it.
        var consult = RecordedConsult.of(author, decisions.scope(), clock.instant(), outcome);
        var recorded = request.consulted(consult);
        Events.emit(listener, new EngineEvent.ArbiterConsulted(stopped.key(), consult, recorded.question()));
        var asking = stopped.record().consulted(Participants.decision(author, outcome.usage()), recorded);
        var newState = outcome instanceof ConsultOutcome.CannotConsult
                ? current.recordUnburnedRound(asking, described.ranBy(stage))
                : current.recordConsultedRound(asking, described.ranBy(stage));
        var aborted = journal.commit(context, newState, stopped.key(), stopped.trace());
        return aborted != null ? new Next.Ended(aborted) : acted(context, newState, stage, recorded, stopped.key());
    }

    /**
     * The engine precheck's owner of a recorded {@link Stop.DecisionNeeded} (D12 as amended
     * 2026-12-07): a pickup that finds the asking round committed with no decision or park after it.
     * The round's recorded consult is acted on exactly as {@link #route} acts on it once committed — a
     * decided one rolled forward to the decision commit, nothing consulted; any other re-raised. A
     * request with no recorded consult re-raises the report the live path raised: the cap's, rebuilt
     * from the recorded count and the frozen law, or the bare request's.
     *
     * @param context the task context the pickup resumes with; never null
     * @param recorded the recorded state whose last round carries {@code asked}; never null
     * @param stage the stage the round ran; never null
     * @param asked the last round's recorded stop; never null
     * @return where the recorded round leads; never null
     */
    Next resumed(TaskContext context, TaskState recorded, StageDefinition stage, Stop.DecisionNeeded asked) {
        if (asked.consult() == null) {
            var report = capReached(context, recorded, stage, asked)
                    .orElseGet(() -> StopEscalation.of(asked).orElseThrow());
            return new Next.Ended(new TaskOutcome.Escalated(recorded, context, report));
        }
        var round = recorded.attempts().getLast().round();
        return acted(context, recorded, stage, asked, new AttemptKey(context.taskId(), stage.name(), round));
    }

    /**
     * Acts on an asking round's committed record, on the live path and on recovery alike (item 14):
     * a decided consult's decision is built from the record and landed with the reset state, the
     * consult count carried; anything else escalates the report the record raises.
     */
    private Next acted(
            TaskContext context, TaskState recorded, StageDefinition stage, Stop.DecisionNeeded asked, AttemptKey key) {
        var built = DecisionBuilder.consulted(stage.name(), asked);
        if (built.isEmpty()) {
            return new Next.Ended(new TaskOutcome.Escalated(
                    recorded, context, StopEscalation.of(asked).orElseThrow()));
        }
        var decision = built.get();
        var reset = recorded.resetAttempts();
        try {
            arbiter.record(context.taskId(), decision, reset);
        } catch (RuntimeException ex) {
            RoundFailures.decisionRecordFailed(key, ex);
            return new Next.Ended(new TaskOutcome.Aborted(recorded, context, key, StackTraces.render(ex)));
        }
        return new Next.Answered(context.withDecision(decision), reset);
    }

    /**
     * The cap's report when {@code stage}'s arbiter has no consult left in {@code state} (NFR-C1), its
     * history the arbiter decisions {@code context} records in the stage; empty for a stage with no arbiter or
     * with budget left.
     */
    private Optional<EscalationReport> capReached(
            TaskContext context, TaskState state, StageDefinition stage, Stop.DecisionNeeded request) {
        var decisions = stage.decisions();
        if (decisions == null || state.consultsUsed() < decisions.maxDecisions()) {
            return Optional.empty();
        }
        var cap = DecisionCapReached.of(decisions.maxDecisions(), context.decisions(), stage.name());
        return Optional.of(new EscalationReport.DecisionNeeded(request.question(), request.options(), List.of(), cap));
    }

    /** The round recorded unburned and committed, then {@code report} escalated — as before the arbiter. */
    private Next escalated(
            TaskContext context,
            TaskState current,
            StageDefinition stage,
            RoundOutcome.Stopped stopped,
            EscalationReport report) {
        var newState = current.recordUnburnedRound(stopped.record(), described.ranBy(stage));
        var aborted = journal.commit(context, newState, stopped.key(), stopped.trace());
        return new Next.Ended(aborted != null ? aborted : new TaskOutcome.Escalated(newState, context, report));
    }

    /** One consult; a throw is a consult that could not be consulted, its stack the reason (NFR-R2). */
    private ConsultOutcome consult(StageExecutor.Request round, Stop.DecisionNeeded request) {
        try {
            return arbiter.consult(round, request);
        } catch (RuntimeException ex) {
            return new ConsultOutcome.CannotConsult(StackTraces.render(ex), ExecutorUsage.none());
        }
    }
}
