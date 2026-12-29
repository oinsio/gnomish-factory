package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.domain.engine.Position;
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome;
import org.jspecify.annotations.Nullable;

/**
 * The one check that a {@code --decision} meets a task that can take one (FR9 of
 * make-run-headless): a decision answers a recorded escalation, or is the reply that approves a
 * gate, so a resume carrying one over any other recorded outcome is a usage error naming the
 * conflict. Both resume routers ({@link GitResumeRunner}, {@link ContainerResumeRunner}) raise it
 * right after {@code task.json} and
 * {@code state.json} are read and before any branch write, so the branch is untouched when the
 * operator reads the message. A gate takes a reply whatever the outcome says (rows 21 to 23 of
 * add-signal-transitions): the position says that a human is waited for. A reply whose signal line is
 * mistyped is refused later, by the task run, since only it reads the line against the law.
 *
 * <p>Implements FR9 of make-run-headless; FR10, FR11 of add-signal-transitions.
 */
final class ResumeDecisionGuard {

    private ResumeDecisionGuard() {}

    /**
     * Refuses a decision where nothing can take one: away from a gate, over an outcome that is not
     * escalated. A resume without a decision passes whatever the branch records.
     *
     * @param taskId the resumed task, as the branch records it
     * @param outcome the branch's recorded outcome, {@code null} for an interrupted run
     * @param position the branch's recorded position
     * @param decision the operator's {@code --decision}, or {@code null} when none was given
     * @throws UsageException when {@code decision} is present, {@code position} is no gate and
     *     {@code outcome} is not {@link RecordedOutcome.Escalated}
     */
    static void requireReplyAdmitted(
            String taskId, @Nullable RecordedOutcome outcome, Position position, @Nullable String decision) {
        if (decision == null || position instanceof Position.AwaitingApproval) {
            return;
        }
        String conflict = outcomeConflict(outcome);
        if (conflict != null) {
            throw new UsageException("--decision answers a recorded escalation or a manual checkpoint, but task \""
                    + taskId + "\" is " + conflict + " — resume it without --decision");
        }
    }

    private static @Nullable String outcomeConflict(@Nullable RecordedOutcome outcome) {
        return switch (outcome) {
            case null -> "an interrupted run with no recorded outcome";
            case RecordedOutcome.Escalated ignored -> null;
            case RecordedOutcome.Completed ignored -> "completed";
            case RecordedOutcome.Paused paused ->
                "already past the manual checkpoint after stage '" + paused.passedStage() + "'";
            case RecordedOutcome.Aborted ignored -> "aborted";
        };
    }
}
