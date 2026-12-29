package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.engine.port.DecisionRound;
import com.github.oinsio.gnomish.domain.engine.port.EngineEventListener;
import com.github.oinsio.gnomish.domain.engine.port.GatedRound;
import com.github.oinsio.gnomish.domain.engine.port.RoundEnd;
import com.github.oinsio.gnomish.domain.engine.port.RoundGate;
import com.github.oinsio.gnomish.domain.engine.port.RunEndingRefusal;
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor;
import com.github.oinsio.gnomish.domain.engine.port.Workspace;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.domain.pipeline.SignalSource;
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;
import java.time.InstantSource;
import java.util.List;

/**
 * The engine's one NeedsDecision transition (design D1 of add-decision-arbiter): the routing of a
 * {@link RoundOutcome.Stopped} round, which {@link StageAttemptLoop} hands here whole, and the
 * resume of such a round found recorded ({@link #resumed}, called by the {@link Engine}'s precheck).
 * A round that stopped on a {@link Stop.DecisionNeeded} of a stage that declares a {@code decisions}
 * section is first put to the stage's arbiter through the {@link DecisionRound} port; every other
 * stop, and a stage with no arbiter, routes exactly as before the arbiter existed.
 *
 * <p>The sequence (D12 as amended 2026-12-07): the consult; the asking round recorded with its
 * {@code decision} participant entry (D10) and its stop carrying the outcome as a {@link
 * RecordedConsult}, in one commit through the {@link AttemptJournal}; then everything that follows is
 * built from that record by the one function the recovery shares. A decided consult's decision
 * ({@link DecisionBuilder#consulted}) is applied through {@link DecisionRound#record}, the task's one
 * decision append (D7), and the run continues from the {@link TaskRun} it answers with (design D17,
 * D23 of model-task-run-aggregate); any other consult escalates the request ({@link
 * StopEscalation#of}, FR6).
 *
 * <p>The consult budget is an engine wall (NFR-C1, D12): a stage at {@code maxDecisions} consults is
 * not consulted again and escalates with {@link DecisionCapReached#report}. A consult that answered is
 * counted ({@link TaskState#recordConsultedRound}); one that could not be consulted spends none
 * ({@link TaskState#recordUnburnedRound}).
 *
 * <p>A consult that throws could not be consulted. A decision append that throws ends the run as
 * {@link TaskOutcome.Aborted} (NFR-R1), its one line written by {@link
 * RoundFailures#decisionRecordFailed}. {@link EngineEvent.ArbiterConsulted} is emitted on the live
 * path before the round's commit; {@link #resumed} consults nothing and emits none (NFR-O1). A
 * decision whose signal moved the task emits {@link EngineEvent.TransitionTaken} after the decision
 * commit, on the live path and on a roll-forward alike, since the transition is taken by that
 * commit; a pickup after it applies nothing and emits none (NFR-O1 of add-signal-transitions).
 *
 * <p>The request is put to the arbiter, recorded and reported with one list of options, the gnome's
 * and those the stage's law adds ({@link Stop.DecisionNeeded#offeredAt}; design D8, D16 of
 * add-signal-transitions). A choice of the law's option gives a signal: the decision commit moves the
 * task (row 17), or records that a limit refused it, and the run ends (row 18).
 *
 * <p>The consult starts an executor, so the {@link RoundGate} is asked before it and told its outcome
 * (design D18 of add-subscription-limit-gate); {@link #resumed} asks nothing.
 *
 * <p>Implements FR4, FR5, FR6, NFR-C1, NFR-O1, NFR-R1, NFR-R2 of add-decision-arbiter; FR6 of add-stage-engine; FR4, FR8,
 * FR10 of add-subscription-limit-gate; FR14 of model-task-run-aggregate; FR7, FR9, NFR-O1 of
 * add-signal-transitions.
 */
final class DecisionTransition {

    private final DecisionRound arbiter;
    private final EngineEventListener listener;
    private final AttemptJournal journal;
    private final DescribedExecutors described;
    private final InstantSource clock;
    private final RoundGate gate;
    private final PipelineDefinition definition;

    /**
     * @param ports the run's collaborators: the decision-round port, the event listener, the
     *     described executors, the clock and the round port; never null
     * @param journal the run's round journal the asking round is committed through; never null
     * @param definition the pipeline the run drives, handed with a decision to the port so the task
     *     run can look up the rule of its signal (design D7 of add-signal-transitions); never null
     */
    DecisionTransition(EnginePorts ports, AttemptJournal journal, PipelineDefinition definition) {
        this.arbiter = ports.decisionRound();
        this.listener = ports.listener();
        this.journal = journal;
        this.described = ports.describedExecutors();
        this.clock = ports.time().clock();
        this.gate = ports.roundGate();
        this.definition = definition;
    }

    /** Where a stopped round leads: the stage ends with an outcome, or continues answered. */
    sealed interface Next {

        /** The stage ended with {@code outcome}: an escalation or an abort. */
        record Ended(TaskOutcome outcome) implements Next {}

        /**
         * The decision is durable: the run continues in {@code context} from {@code state}, at the
         * stage its position names. That is the stage that asked, or the target of the signal the
         * decision gave (row 17 of add-signal-transitions).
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
        var stop = stopped.record().stop();
        if (decisions == null || !(stop instanceof Stop.DecisionNeeded asked)) {
            return escalated(
                    context, current, stage, stopped, StopEscalation.of(stop).orElseThrow());
        }
        // D8, D16 of add-signal-transitions: from here on one list, the gnome's options and the law's.
        var request = asked.offeredAt(stage);
        var cap = DecisionCapReached.report(context, current, stage, request);
        if (cap.isPresent()) {
            var offered =
                    new RoundOutcome.Stopped(stopped.key(), stopped.record().offered(request), stopped.trace());
            return escalated(context, current, stage, offered, cap.get());
        }
        var author = described.executorOf(decisions).name();
        var outcome = consult(
                new StageExecutor.Request(
                        context, stage, workspace, stopped.key().attempt(), List.of(), new EntryExplanation.NoReason()),
                request,
                new GatedRound.Consult(author, decisions.executor()));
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
            var report = DecisionCapReached.report(context, recorded, stage, asked)
                    .orElseGet(() -> StopEscalation.of(asked).orElseThrow());
            return new Next.Ended(new TaskOutcome.Escalated(recorded, context, report));
        }
        var round = recorded.attempts().getLast().round();
        return acted(context, recorded, stage, asked, new AttemptKey(context.taskId(), stage.name(), round));
    }

    /**
     * Acts on an asking round's committed record, on the live path and on recovery alike (item 14):
     * a decided consult's decision is built from the record and applied as the event "arbiter
     * decided" through the port, and the run continues from the context and the state of the task
     * run the port answers with (design D17, D23 of model-task-run-aggregate), the consult count
     * carried; anything else escalates the report the record raises. The engine computes no state
     * after a decision itself. A decision whose signal a limit refused ends the run with the
     * transition-stopped report of what the commit recorded (row 18 of add-signal-transitions).
     */
    private Next acted(
            TaskContext context, TaskState recorded, StageDefinition stage, Stop.DecisionNeeded asked, AttemptKey key) {
        var built = DecisionBuilder.consulted(stage.name(), asked);
        if (built.isEmpty()) {
            return new Next.Ended(new TaskOutcome.Escalated(
                    recorded, context, StopEscalation.of(asked).orElseThrow()));
        }
        var decision = built.get();
        TaskRun applied;
        try {
            applied = arbiter.record(context.taskId(), decision, definition);
        } catch (RuntimeException ex) {
            RoundFailures.decisionRecordFailed(key, ex);
            return new Next.Ended(new TaskOutcome.Aborted(recorded, context, key, StackTraces.render(ex)));
        }
        // NFR-O1 of add-signal-transitions: a decision whose signal moved the task (row 17) is
        // announced once, after the decision commit landed it.
        TransitionEvents.taken(context.taskId(), recorded, applied.state())
                .ifPresent(taken -> Events.emit(listener, taken));
        return RefusedTransition.recorded(definition, applied.state())
                .map(refused -> stopped(applied, refused))
                .orElseGet(() -> new Next.Answered(applied.context(), applied.state()));
    }

    /**
     * The committed decision's signal was refused: announced here, where the refusal is first decided,
     * and escalated. A pickup that reads it from the record announces nothing (NFR-O1 of
     * add-signal-transitions).
     */
    private Next stopped(TaskRun applied, PositionChoice.Refused refused) {
        var context = applied.context();
        Events.emit(listener, new EngineEvent.TransitionRefused(context.taskId(), refused, SignalSource.ARBITER));
        return new Next.Ended(new TaskOutcome.Escalated(
                applied.state(), context, TransitionStoppedReport.of(refused, applied.state())));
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

    /**
     * One consult between the round port's asking and telling (D18); a throw could not be consulted
     * (NFR-R2) — but a {@link RunEndingRefusal}, which is the run's and leaves it unrecorded (D3).
     */
    private ConsultOutcome consult(StageExecutor.Request round, Stop.DecisionNeeded request, GatedRound.Consult gated) {
        var admission = gate.admit(gated);
        ConsultOutcome outcome;
        try {
            outcome = arbiter.consult(round, request);
        } catch (RunEndingRefusal refused) {
            throw refused; // the run's refusal, never a consult that could not be consulted (D3)
        } catch (RuntimeException ex) {
            outcome = new ConsultOutcome.CannotConsult(StackTraces.render(ex), ExecutorUsage.none(), List.of());
        }
        gate.told(admission, new RoundEnd.Consulted(outcome));
        return outcome;
    }
}
