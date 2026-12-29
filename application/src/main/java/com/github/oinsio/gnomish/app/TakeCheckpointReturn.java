package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.AppliedRun;
import com.github.oinsio.gnomish.app.port.tracker.ParkReason;
import com.github.oinsio.gnomish.app.take.DecisionAck;
import com.github.oinsio.gnomish.app.take.TakeOutcomeMapper;
import com.github.oinsio.gnomish.app.take.TakeResult;
import com.github.oinsio.gnomish.domain.engine.RunChange;
import com.github.oinsio.gnomish.domain.engine.TaskRun;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.status.ReportPlane;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.Optional;

/**
 * Continues a gate a human returned to work, from its checkpoint park or from its mismatch park (rows
 * 21, 22 and 23 of add-signal-transitions' state table and its design D25; design D2, D7 of
 * make-checkpoint-gate-durable). The return itself is the approval, and the last tracker reply since the
 * last acknowledge, when there is one, is recorded with it. As at an escalation ({@link
 * TakeDecisionResume}), only the last reply counts, and the acknowledge that follows it consumes the
 * ones before it.
 *
 * <p>The durable steps come in one order: the approval commit, the acknowledge, the first round of the
 * next stage. A kill after the commit leaves an acknowledge owed, which the next pickup finds by the
 * decision the branch records and posts ({@link AnsweredTipRedrive}); a kill after the acknowledge
 * leaves nothing owed, and the next pickup continues.
 *
 * <p>Two replies write nothing: no commit, no acknowledge, no round. A reply that meets a gate the law
 * cannot open sends the gate to the engine as it stands, which parks the task as the pipeline mismatch;
 * the reply stays pending, and the return that follows the fix collects it. A reply whose signal line is
 * mistyped parks the task again with a report naming the line. That park is a checkpoint, unless the law
 * lost what the gate rests on: a checkpoint would promise an approval nobody can give, so the park is
 * then the mismatch's. A return that adds no new reply reads the same reply again and is answered the
 * same way, and a later reply takes its place.
 *
 * <p>One class serves both execution modes, through {@link ResumeMechanics}.
 *
 * <p>Implements FR3, FR4 of make-checkpoint-gate-durable; FR12 of harden-task-branch-contract; FR10,
 * FR11, FR15, NFR-R1, NFR-S2 of add-signal-transitions.
 *
 * @param <B> the loaded-branch bundle {@code mechanics} produces
 * @param mechanics supplies the approval write and the resumed run; never null
 */
record TakeCheckpointReturn<B extends ResumedBranch>(ResumeMechanics<B> mechanics) {

    /**
     * Approves the gate of a checkpoint returned with no reply, and runs the engine from where it leads.
     *
     * @param order the take order being resumed; never null
     * @param branch the loaded branch, at a gate the law still opens, its checkpoint park recorded and
     *     delivered; never null
     * @return the mapped result of the engine run
     */
    TakeResult resumeWithoutReply(TakeOrder order, B branch) {
        TaskRun approved = AppliedRun.of(
                mechanics.approveCheckpoint(order, branch, Optional.empty()),
                "the return of the checkpoint of " + branch.taskId());
        return mechanics.resumeWithoutDecision(order, branch, approved.state());
    }

    /**
     * Hands the reply to the task run and continues by its answer.
     *
     * @param order the take order being resumed: the tracker the reply is acknowledged on; never null
     * @param branch the loaded branch, at the gate, a park of the gate recorded and delivered; never null
     * @param finalState the state the branch records, at the gate; never null
     * @param gate the stage that passed; never blank
     * @param reply the last reply since the last acknowledge; never blank
     * @return the mapped result of the engine run, or {@link TakeResult.AwaitingHuman} when the reply was
     *     refused and the task parked again
     */
    TakeResult resumeWithReply(TakeOrder order, B branch, TaskState finalState, String gate, String reply) {
        RunChange answer;
        try {
            answer = DecisionAck.appendThenAcknowledge(
                    order.tracker(),
                    order.ref(),
                    reply,
                    () -> mechanics.approveCheckpoint(order, branch, Optional.of(reply)));
        } catch (GateReplyRefusedException refused) {
            return parkedAgain(order, finalState, gate, refused);
        }
        return answer instanceof RunChange.Applied(var decided)
                ? mechanics.resumeDecided(order, branch, decided.context(), decided.state())
                : mechanics.resumeWithoutDecision(order, branch, finalState);
    }

    /**
     * Parks the task again. The branch still records its park, so only the tracker is written, as for a
     * question put again ({@link TakeDecisionResume}).
     */
    private static TakeResult parkedAgain(
            TakeOrder order, TaskState finalState, String gate, GateReplyRefusedException refused) {
        ParkReason reason =
                refused.mismatch().map(TakeOutcomeMapper::parkReason).orElse(ParkReason.CHECKPOINT);
        String signals =
                TransitionStoppedRender.signalLines(order.run().definition().findStage(gate));
        String report = report(gate, refused, signals);
        order.tracker().park(order.ref(), reason, report);
        return new TakeResult.AwaitingHuman(finalState, reason, report);
    }

    /** The comment of the second park: the line, what became of it, the signals of the gate, the way on. */
    private static String report(String gate, GateReplyRefusedException refused, String signals) {
        return "The last reply opens with this line, which gives no signal a human may give at this checkpoint:\n"
                + ReportPlane.COMMENT.block(refused.openingLine())
                + "\n\nThe checkpoint after stage '"
                + ReportPlane.COMMENT.field(UntrustedText.branchDocument(gate))
                + "' was not approved, and nothing was recorded.\n"
                + refused.mismatch()
                        .map(gone -> TerminalOutcomeRender.renderEscalation(gone, ReportPlane.COMMENT) + "\n")
                        .orElse("")
                + (signals.isEmpty() ? "No rule of this stage takes a signal from a human." : signals)
                + "\n\nPost a new reply, then move the task back to ready. "
                + (refused.mismatch().isPresent()
                        ? "Until the pipeline is fixed, only a reply that gives a signal a human may give opens the"
                                + " checkpoint."
                        : "A reply that does not begin with the word 'signal' approves the checkpoint and is recorded"
                                + " as a decision.")
                + " A return without a new reply reads the same line again.";
    }
}
