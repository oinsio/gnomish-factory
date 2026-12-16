package com.github.oinsio.gnomish.status;

import com.github.oinsio.gnomish.domain.engine.AttemptRecord;
import com.github.oinsio.gnomish.domain.engine.EngineEvent;
import com.github.oinsio.gnomish.domain.engine.EscalationKind;
import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.domain.engine.Position;
import com.github.oinsio.gnomish.domain.engine.TaskOutcome;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.logtext.LogText;
import org.jspecify.annotations.Nullable;

/**
 * The text of the lines {@link LoggingEventListener} writes when something ends: the attempt line
 * (FR3 of fix-untruthful-operator-reports), the run's closing line with its escalation kind (FR8),
 * and a decision request's question (FR9). Each word is read from its owner, never spelled here:
 * the round's result from {@link AttemptRecord.Result#wire()} (design D15), the kind
 * from {@link EscalationKind#word}; a stage name and the task id leave through the log exit, since
 * the pipeline's manifest and the tracker choose them (NFR-S1), and the question through its
 * carrier's bounded excerpt.
 *
 * <p>Implements FR3, FR8, FR9 of fix-untruthful-operator-reports.
 */
final class OutcomeLines {

    private OutcomeLines() {}

    /**
     * The attempt line: the stage and the number of the attempt that finished, the round's result —
     * the last recorded round of the new state, as the event's contract names it — the position
     * after it, and the stage's attempts used.
     *
     * @param finished the event; its new state's attempts never empty
     * @return the line; never null
     */
    static String attemptFinished(EngineEvent.AttemptFinished finished) {
        TaskState state = finished.newState();
        return "attempt finished: stage=" + LogText.forLog(finished.key().stage())
                + ", attempt=" + finished.key().attempt()
                + ", result="
                + state.attempts().getLast().result().wire()
                + ", position=" + position(state.position())
                + ", stageAttempts=" + state.attemptsUsed();
    }

    /**
     * The run's closing line: the outcome's kind and, for an escalation, the kind's word.
     *
     * @param outcome the run's outcome; never null
     * @return the line; never null
     */
    static String taskFinished(TaskOutcome outcome) {
        String line = "task finished: outcome=" + outcome.getClass().getSimpleName();
        if (outcome instanceof TaskOutcome.Escalated escalated) {
            return line + ", kind=" + EscalationKind.word(escalated.report());
        }
        return line;
    }

    /**
     * The question line of a {@code decisionNeeded} escalation: the task and the gnome's question as
     * one log-safe excerpt of at most {@code cap} characters.
     *
     * @param taskId the task's id; never blank
     * @param outcome the run's outcome; never null
     * @param cap the most characters of the question's excerpt
     * @return the line, or null when the run did not end in a decision request
     */
    static @Nullable String question(String taskId, TaskOutcome outcome, int cap) {
        if (outcome instanceof TaskOutcome.Escalated escalated
                && escalated.report() instanceof EscalationReport.DecisionNeeded needed) {
            return "decision requested: task=" + LogText.forLog(taskId) + ", question="
                    + needed.question().excerpt(cap);
        }
        return null;
    }

    /**
     * The stage's name, {@code awaitingApproval(<stage>)} at a checkpoint, or {@code pipelineEnd};
     * the one rendering of a position on the listener's lines, the run-start line's included (D1,
     * D13 clause 2 of fix-untruthful-operator-reports).
     */
    static String position(Position position) {
        return switch (position) {
            case Position.AtStage atStage -> LogText.forLog(atStage.name());
            case Position.AwaitingApproval gate -> "awaitingApproval(" + LogText.forLog(gate.stage()) + ")";
            case Position.PipelineEnd _ -> "pipelineEnd";
        };
    }
}
