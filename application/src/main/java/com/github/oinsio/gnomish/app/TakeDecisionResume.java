package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.AppliedRun;
import com.github.oinsio.gnomish.app.port.tracker.HumanReply;
import com.github.oinsio.gnomish.app.port.tracker.ParkReason;
import com.github.oinsio.gnomish.app.take.DecisionAck;
import com.github.oinsio.gnomish.app.take.TakeOutcomeMapper;
import com.github.oinsio.gnomish.app.take.TakeResult;
import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.domain.engine.RunChange;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import com.github.oinsio.gnomish.domain.engine.TaskRun;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import java.util.ArrayList;
import java.util.List;

/**
 * Resumes an {@code ESCALATION}-kind park: {@code branch.outcome()} is {@code Escalated}, and the
 * park reason of {@code lastEscalation}, which {@link TakeOutcomeMapper#parkReason} alone gives, is
 * {@link ParkReason#ESCALATION}. It collects the human replies posted since the last ack (FR12) and
 * returns the task through the task repository: with the freshest pending reply when there is one,
 * committed to the branch and then acknowledged, in that order (FR12 of
 * harden-task-branch-contract), and with no reply otherwise. The task run decides inside the write
 * what the return changes (design D8, D17 as amended, of model-task-run-aggregate), and this class
 * reads its answer: an applied return runs the engine from the applied run, and a question the run
 * still asks — a question the gnome asked or a stopped transition — is put again with the park
 * comment and no write (FR13, design D12; D11 of add-signal-transitions).
 *
 * <p>A return with no reply of a spent attempt limit or a spent budget (FR7 of
 * define-executor-contract) is applied: the human returning the task to work is itself the
 * confirmation (design D12), as for a decision-less {@code run --resume} through {@link
 * EscalationResume#resume}. A pending reply is still passed through when present, since it is
 * meaningful context even though not required.
 *
 * <p>Not for an {@code INFRA}-kind park: those are resumed through {@link #resumeReturned}
 * instead; a caller error if routed to {@link #resume} (checked eagerly). {@link
 * TakeLoadedBranchRoutes} is the caller that decides.
 *
 * <p>No write of this class carries a state it computed: every return reaches {@link
 * ResumeMechanics#appendDecision} or {@link ResumeMechanics#resumeFrom}, and the engine runs from
 * the state the write applied — never memory alone (FR8, design D4, D7 of
 * make-checkpoint-gate-durable). A return that lands nothing touches no box in either medium,
 * because no step removes a kept box before a lifecycle write (design D20 of
 * model-task-run-aggregate).
 *
 * <p>One class serves both execution modes: the dialog is a tracker conversation and identical in
 * either, and the engine run it ends in is reached through {@link ResumeMechanics} (design D8 of
 * add-serve-sandbox-lifecycle).
 *
 * <p>Implements FR12, FR13 of add-tracker-port; FR1 of add-serve-sandbox-lifecycle; FR7, FR8 of
 * make-checkpoint-gate-durable; FR9, FR14 of model-task-run-aggregate; FR7 of
 * add-signal-transitions.
 *
 * @param <B> the loaded-branch bundle {@code mechanics} produces
 * @param mechanics supplies the branch-side returns and the resumed run; never null
 */
public record TakeDecisionResume<B extends ResumedBranch>(ResumeMechanics<B> mechanics) {

    /**
     * Returns an {@code ESCALATION}-kind park, with the pending reply or with none, and continues
     * from the answer of the write (see class javadoc for the precondition: this method must only be
     * called for an {@code ESCALATION}-kind park).
     *
     * <p>Implements FR12, FR13 of add-tracker-port.
     *
     * @param order the take order being resumed: the clone (never mutated) and the tracker used
     *     for decision collection, ack and park
     * @param branch the loaded branch; the park reason of {@code lastEscalation()} must be {@link
     *     ParkReason#ESCALATION}
     * @param finalState the escalated state the park was produced from
     * @return {@link TakeResult.AwaitingHuman} for a restated re-park, or the mapped result of the
     *     resumed engine run
     * @throws IllegalStateException if {@code branch.lastEscalation()} is not an {@code
     *     ESCALATION}-kind report
     */
    public TakeResult resume(TakeOrder order, B branch, TaskState finalState) {
        EscalationReport last = branch.lastEscalation();
        if (last == null || TakeOutcomeMapper.parkReason(last) != ParkReason.ESCALATION) {
            throw new IllegalStateException(
                    "TakeDecisionResume.resume called for a non-ESCALATION-kind escalation: " + last);
        }
        List<HumanReply> replies = order.tracker().collectDecisions(order.ref());
        if (!replies.isEmpty()) {
            return ackAndResume(order, branch, finalState, replies.getLast());
        }
        RunChange answer = mechanics.resumeFrom(order, branch);
        return switch (answer) {
            case RunChange.StillAsked(var asking) -> reparkRestatingQuestion(asking, order, branch, finalState);
            case RunChange.Applied _, RunChange.Unchanged _, RunChange.Refused _ -> {
                TaskRun run = AppliedRun.of(answer, returnOf(branch));
                yield mechanics.resumeDecided(order, branch, run.context(), run.state());
            }
        };
    }

    /**
     * Continues a recorded non-decision outcome on a return without a reply — an {@code INFRA}-kind
     * escalation returned after the fix, an {@code Aborted} visit retried, or a legacy {@code
     * Paused} recorded past its stage: the return lands first through the resumed write, consuming
     * the outcome in one commit with the state the task run gives the continuation, then the engine
     * runs once from that state (FR7, design D4 of make-checkpoint-gate-durable). The run opens a
     * visit for an escalation, which keeps a {@code CannotVerify} stop on the record from being
     * re-raised, and keeps the state as recorded for any other outcome, which burned no budget a
     * return should restore (row 14 of model-task-run-aggregate's state table).
     *
     * <p>Implements FR7, FR8 of make-checkpoint-gate-durable; FR14 of model-task-run-aggregate.
     *
     * @param branch the loaded branch; its {@code outcome()} is recorded and is not {@code
     *     Completed}
     * @param finalState the state the outcome was recorded with
     * @return the mapped result of the resumed engine run
     * @throws com.github.oinsio.gnomish.app.port.ResumedWriteRefusedException when the tip records
     *     no outcome; nothing was written and nothing ran
     */
    public TakeResult resumeReturned(TakeOrder order, B branch, TaskState finalState) {
        TaskRun run = AppliedRun.of(mechanics.resumeFrom(order, branch), returnOf(branch));
        return mechanics.resumeWithoutDecision(order, branch, run.state());
    }

    /**
     * Re-parks a returned task whose question has no answer yet with the same comment a fresh
     * escalation park posts — the question, the task's decisions, the return path — composed by
     * {@link EscalationParkComment}; the decisions are the branch's, read through the mapper (D9 as
     * amended 2026-12-07, D15 of add-decision-arbiter). A stopped transition's comment also names
     * the {@code Signal:} lines a human may give at its stage, read from the order's law (D11 of
     * add-signal-transitions).
     */
    private TakeResult reparkRestatingQuestion(
            EscalationReport asking, TakeOrder order, B branch, TaskState finalState) {
        // No delivery fence precedes the re-park, so it carries no delivery note.
        String report = EscalationParkComment.compose(
                asking, order.run().definition(), branch.context().decisions(), "");
        order.tracker().park(order.ref(), ParkReason.ESCALATION, report);
        return new TakeResult.AwaitingHuman(finalState, ParkReason.ESCALATION, report);
    }

    private TakeResult ackAndResume(TakeOrder order, B branch, TaskState finalState, HumanReply latest) {
        // FR12 of harden-task-branch-contract: the decision is durable on the branch BEFORE its
        // acknowledge posts. Acknowledging first would, on a kill between the two, consume the reply
        // — the next collection starts after the ack — while the branch still carries no answer.
        // The intent hands the acknowledge the context of the applied run; its state is kept here.
        List<TaskRun> landed = new ArrayList<>(1);
        TaskContext decided = DecisionAck.appendThenAcknowledge(order.tracker(), order.ref(), latest.body(), () -> {
            TaskRun run = AppliedRun.of(
                    mechanics.appendDecision(
                            order.run().cloneDir(),
                            branch,
                            finalState,
                            latest.body(),
                            order.run().definition()),
                    returnOf(branch));
            landed.add(run);
            return run.context();
        });
        return mechanics.resumeDecided(order, branch, decided, landed.getFirst().state());
    }

    /** The subject a broken return is named by: an applied run is the only answer a return may have. */
    private static String returnOf(ResumedBranch branch) {
        return "the return of task " + branch.taskId();
    }
}
