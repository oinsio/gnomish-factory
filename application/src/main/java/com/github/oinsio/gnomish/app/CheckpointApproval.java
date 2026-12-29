package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.AppliedRun;
import com.github.oinsio.gnomish.app.port.ResumedWriteRefusedException;
import com.github.oinsio.gnomish.app.port.TaskRepository;
import com.github.oinsio.gnomish.domain.engine.DecisionBuilder;
import com.github.oinsio.gnomish.domain.engine.Position;
import com.github.oinsio.gnomish.domain.engine.RecordedRuleCheck;
import com.github.oinsio.gnomish.domain.engine.RunChange;
import com.github.oinsio.gnomish.domain.engine.RunCommand;
import com.github.oinsio.gnomish.domain.engine.SignalLine;
import com.github.oinsio.gnomish.domain.engine.TaskRun;
import com.github.oinsio.gnomish.domain.engine.UnhonouredLine;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The one way a resume opens a gate (design D2, D7 of make-checkpoint-gate-durable; design D17 of
 * model-task-run-aggregate), with the human's reply or with none. Without one the approval is the
 * {@link RunCommand.Approve} command, naming the gate read off the tip and the pinned definition; a
 * reply is the {@link RunCommand.ReturnWithReply} command, which carries what the one decision builder
 * made of its text ({@link GateReply}). Either is applied through {@link TaskRepository#apply}, and the
 * task run decides inside the write where the gate leads: by the reply's signal, else by the pending
 * signal, else to the stage's exit (rows 21 and 22 of add-signal-transitions). The continuation runs
 * from the context and the state of the run the write applied. This class never asks whether a reply
 * gives a signal: it hands the reply over and reads the answer.
 *
 * <p>Shared by the four callers that hold a pinned definition: the two {@code run} continuations
 * ({@link GitResumeContinuation#resumePaused}, {@link ContainerResumeOutcomes#resumePaused}) and the
 * two {@code take} mechanics ({@link HostResumeMechanics#approveCheckpoint}, {@link
 * ContainerResumeMechanics#approveCheckpoint}).
 *
 * <p>Implements FR3, FR4, FR7 of make-checkpoint-gate-durable; FR9, FR14 of
 * model-task-run-aggregate; FR10, FR11, FR15, NFR-O1, NFR-S2 of add-signal-transitions.
 */
final class CheckpointApproval {

    private static final Logger log = LoggerFactory.getLogger(CheckpointApproval.class);

    private CheckpointApproval() {}

    /**
     * Applies the approval, with the reply when there is one, and returns the answer of
     * the write. A refusal arrives as the exception the write throws; an answer an approval cannot have
     * is an internal fault.
     *
     * <p>A transition the approval took, by the gate's pending signal or by the reply's, is announced
     * once, here, after its commit landed ({@link HumanTransition}; NFR-O1 of add-signal-transitions).
     *
     * <p>A gate the law cannot open, because its pending signal lost its rule or its stage left the
     * pipeline, is answered {@link RunChange.Mismatched} (FR15 of add-signal-transitions): nothing is
     * written and the reply is not recorded. The caller then runs the engine from the run as recorded,
     * which ends as the same mismatch before any round. A reply whose signal the law gives a human
     * there is applied all the same (design D25).
     *
     * @param repository the medium's lifecycle writer; never null
     * @param recorded the run read off the tip; its position is a gate
     * @param definition the task's pinned pipeline; the gate's stage is resolved against it
     * @param reply the human's reply; empty for a bare return
     * @return {@link RunChange.Applied} with the run past the gate, or {@link RunChange.Mismatched}; no
     *     other answer
     * @throws IllegalStateException when {@code recorded} is not at a gate, or when the write answers
     *     anything else; nothing was written
     * @throws GateReplyRefusedException when the reply opens with a signal line that gives no signal;
     *     nothing was written, and the one warning names the line
     * @throws com.github.oinsio.gnomish.app.port.CheckpointApprovalRefusedException when the tip no
     *     longer sits at this gate; nothing was written, and a kept box is left as it was, since no
     *     step removes one before a lifecycle write (design D20 of model-task-run-aggregate)
     */
    static RunChange approve(
            TaskRepository repository, TaskRun recorded, PipelineDefinition definition, Optional<GateReply> reply) {
        String taskId = recorded.context().taskId();
        if (!(recorded.state().position() instanceof Position.AwaitingApproval gate)) {
            throw new IllegalStateException("the tip of " + taskId + " is at "
                    + recorded.state().position() + ", not at a gate; nothing to approve");
        }
        RunChange answer = reply.isPresent()
                ? answered(repository, recorded, definition, reply.get())
                : repository.apply(taskId, new RunCommand.Approve(gate, definition));
        if (!(answer instanceof RunChange.Mismatched)) {
            HumanTransition.announce(recorded.state(), AppliedRun.of(answer, "the approval of the gate of " + taskId));
        }
        return answer;
    }

    /**
     * Applies {@code reply} at the gate. A {@code Supersedes} line that names no earlier record refuses
     * nothing: the reply is recorded, and the line is reported once the commit landed.
     */
    private static RunChange answered(
            TaskRepository repository, TaskRun recorded, PipelineDefinition definition, GateReply reply) {
        String taskId = recorded.context().taskId();
        DecisionBuilder.Answer answer = reply.answer(recorded, definition);
        RunChange change;
        try {
            change = repository.apply(taskId, new RunCommand.ReturnWithReply(answer, definition));
        } catch (ResumedWriteRefusedException refusal) {
            throw refused(recorded, definition, reply, answer, refusal);
        }
        if (change instanceof RunChange.Applied) {
            ResumeDecisionCommit.reported(taskId, answer, reply::minted);
        }
        return change;
    }

    /**
     * The refusal to throw. The run refuses every reply whose signal line gives no signal, so such a
     * reply names its line to the human; any other refusal, a tip that moved, leaves as the write threw
     * it, with no word about the reply. The refusal also carries what the law lost at the gate, so the
     * human is not told that another text would approve a checkpoint nothing can approve.
     */
    private static RuntimeException refused(
            TaskRun recorded,
            PipelineDefinition definition,
            GateReply reply,
            DecisionBuilder.Answer answer,
            ResumedWriteRefusedException refusal) {
        if (!(answer.unhonoured().orElse(null) instanceof UnhonouredLine.OfSignal(var opening))) {
            return refusal;
        }
        String taskId = recorded.context().taskId();
        var line = reply.minted(opening);
        log.warn(
                OperatorEvent.GATE_REPLY_REFUSED.head()
                        + "resume: the reply at the gate of task {} opens with '{}', which is not '{}' naming a signal a"
                        + " human may give there, so the gate was not approved and nothing was written",
                taskId,
                line.forLog(),
                SignalLine.FORM);
        return new GateReplyRefusedException(
                taskId, line, RecordedRuleCheck.missing(definition, recorded.state()), refusal);
    }

    /**
     * The {@code run --resume} checkpoint continuation, shared by {@link
     * GitResumeContinuation#resumePaused} and {@link ContainerResumeOutcomes#resumePaused}: at a
     * gate, whether or not its park was recorded, the approval commit opens it (FR4); a legacy
     * {@code paused} outcome recorded past its stage, which no gate holds, is returned with no reply,
     * and the task run consumes it with the state kept as recorded (FR7, design D4; row 14 of
     * model-task-run-aggregate's state table), as {@code take}'s return of the same tip is. Either
     * way one commit lands before the engine runs, and the container continuation settles its kept
     * box only after it (design D20 of model-task-run-aggregate).
     *
     * @param reply the operator's {@code --decision}; empty at a pause past its stage, where {@link
     *     ResumeDecisionGuard} refused one
     * @return the run the engine continues from, past the gate or, when the law cannot open it, the run
     *     as recorded; and whether {@code reply} went unrecorded with it
     * @throws GateReplyRefusedException as {@link #approve}
     * @throws ResumedWriteRefusedException when the tip no longer records the outcome; nothing was
     *     written
     */
    static PauseContinuation continuePause(
            TaskRepository repository, TaskRun recorded, PipelineDefinition definition, Optional<GateReply> reply) {
        if (recorded.state().atGate()) {
            return approve(repository, recorded, definition, reply) instanceof RunChange.Applied(var approved)
                    ? new PauseContinuation(approved, false)
                    : new PauseContinuation(recorded, reply.isPresent());
        }
        String taskId = recorded.context().taskId();
        TaskRun returned = AppliedRun.of(
                repository.apply(taskId, new RunCommand.ReturnWithoutReply()),
                "the return of the paused task " + taskId);
        return new PauseContinuation(returned, false);
    }
}
