package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.domain.engine.Decision;
import com.github.oinsio.gnomish.domain.engine.DecisionBuilder;
import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.domain.engine.HumanAuthor;
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.time.Instant;
import java.util.ArrayList;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The human-reply-to-{@link Decision} plumbing both {@link TakeResumeRunner#appendDecision} and
 * {@link TakeContainerResumeRunner#appendDecision} repeat verbatim (design D12 of add-tracker-port):
 * stamping the escalated stage and author onto the collected reply, then folding it into a copy of
 * the resumed {@link TaskContext} — the part of "commit the decision" that is identical across the
 * two media; each caller still owns its own branch write (a worktree commit vs. a bare-objects
 * write over a disposed environment). The decision itself is built by {@link DecisionBuilder}, the one
 * builder the {@code run} path's {@link EscalationResume} calls too, and {@link #appendTo} is the
 * fold both paths share (design D8 of extract-agent-round-runner).
 *
 * <p>{@link #reported} is the one place a reply's mistyped {@code Supersedes} line — one beginning
 * with the word that is not {@code Supersedes: #<n>} naming an earlier record — is reported, for the
 * {@code take} and the {@code run} path alike (design D8 as amended 2026-12-07, task 5.4a, of
 * add-decision-arbiter).
 *
 * <p>Implements FR8, FR9 of add-decision-arbiter.
 */
final class ResumeDecisionCommit {

    private static final Logger log = LoggerFactory.getLogger(ResumeDecisionCommit.class);

    private ResumeDecisionCommit() {}

    /**
     * Builds the {@link Decision} for {@code text} through the one builder, {@link
     * DecisionBuilder#answering}, authored {@link HumanAuthor#TRACKER}: scoped to the stage the park's position names,
     * and recording the question and options of {@code consumed} when it is an escalated decision
     * request (design D4 as amended, D8 of extract-agent-round-runner). {@code consumed} is the
     * outcome the tip records, as the resume read it from the registered commit's {@code task.json}
     * — never the carried-forward {@code lastEscalation}. {@code recorded} is the context the same
     * read loaded: its decisions are the ones a {@code Supersedes: #<n>} line may name, and its task
     * id the one a mistyped line is reported under, minted as tracker text (D8 of
     * add-decision-arbiter). {@code at} is the instant the caller read from its own time source,
     * never a clock of this class's (FR18 of supervise-daemon-loops-and-embed-dashboard).
     */
    static Decision decisionFor(
            TaskState finalState, @Nullable RecordedOutcome consumed, TaskContext recorded, String text, Instant at) {
        EscalationReport report =
                consumed instanceof RecordedOutcome.Escalated(EscalationReport escalated) ? escalated : null;
        return reported(
                recorded.taskId(),
                DecisionBuilder.answering(
                        finalState.position(), report, recorded.decisions(), text, HumanAuthor.TRACKER, at),
                UntrustedText::tracker);
    }

    /**
     * Returns the decision {@code answer} carries, after one WARN when the reply's first line is a
     * mistyped {@code Supersedes} line: the decision is recorded overruling none, and the operator
     * sees the veto that was not honoured by the task and the line (D8 as amended 2026-12-07, task
     * 5.4a, of add-decision-arbiter). The line is the human's text, so it is minted in the family it
     * was captured in and leaves through the log exit, which flattens and bounds it as every other
     * tracker text in a log line. Both reply paths reach it — the {@code take} path through {@link
     * #decisionFor}, the {@code run} path from {@link EscalationResume}.
     *
     * @param taskId the task the reply was given for
     * @param answer what {@link DecisionBuilder#answering} made of the reply
     * @param family the mint of the medium the reply came from: {@link UntrustedText#tracker} for a
     *     tracker reply, {@link UntrustedText#operator} for {@code --decision}
     * @return the decision to record
     */
    static Decision reported(String taskId, DecisionBuilder.Answer answer, Function<String, UntrustedText> family) {
        String mistyped = answer.mistypedLine();
        if (mistyped != null) {
            log.warn(
                    OperatorEvent.SUPERSEDE_LINE_MISTYPED.head()
                            + "resume: the reply for task {} opens with '{}', which is not 'Supersedes: #<n>'"
                            + " naming an earlier decision record, so it is recorded overruling none",
                    taskId,
                    family.apply(mistyped).forLog());
        }
        return answer.decision();
    }

    /** Returns a copy of {@code context} with {@code decision} appended to its decision history. */
    static TaskContext appendTo(TaskContext context, Decision decision) {
        var decisions = new ArrayList<>(context.decisions());
        decisions.add(decision);
        return new TaskContext(context.taskId(), context.title(), context.body(), decisions);
    }
}
