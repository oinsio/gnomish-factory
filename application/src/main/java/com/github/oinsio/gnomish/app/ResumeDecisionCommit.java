package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.domain.engine.Decision;
import com.github.oinsio.gnomish.domain.engine.DecisionBuilder;
import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.domain.engine.HumanAuthor;
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome;
import com.github.oinsio.gnomish.domain.engine.SignalLine;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.domain.engine.UnhonouredLine;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.time.Instant;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The human-reply-to-{@link Decision} plumbing both {@link TakeResumeRunner#appendDecision} and
 * {@link TakeContainerResumeRunner#appendDecision} repeat verbatim (design D12 of add-tracker-port):
 * stamping the escalated stage and author onto the collected reply — the part of "commit the
 * decision" that is identical across the two media; each caller still owns its own branch write (a
 * worktree commit vs. a bare-objects write). The decision itself is built by {@link
 * DecisionBuilder}, the one builder the {@code run} path's {@link EscalationResume} calls too
 * (design D8 of extract-agent-round-runner). The fold of the decision into the task context is the
 * task run's, inside the write (design D17 of model-task-run-aggregate).
 *
 * <p>{@link #reported} is the one place a line a reply opens with is reported when its decision does
 * not carry the directive the line meant ({@link UnhonouredLine}), for the {@code take} and the {@code
 * run} path alike: a {@code Supersedes} line that names no earlier record (design D8 as amended
 * 2026-12-07, task 5.4a, of add-decision-arbiter), and a {@code Signal} line that gives no signal
 * (FR10 of add-signal-transitions).
 *
 * <p>Implements FR8, FR9 of add-decision-arbiter; FR10, NFR-S2, NFR-O1 of add-signal-transitions.
 */
final class ResumeDecisionCommit {

    private static final Logger log = LoggerFactory.getLogger(ResumeDecisionCommit.class);

    private ResumeDecisionCommit() {}

    /**
     * Builds the answer for {@code text}, the {@link Decision} and what is reported of its first line, through the one builder, {@link
     * DecisionBuilder#answering}, authored {@link HumanAuthor#TRACKER}: scoped to the stage the park's position names,
     * and recording the question and options of {@code consumed} when it is an escalated decision
     * request (design D4 as amended, D8 of extract-agent-round-runner). {@code consumed} is the
     * outcome the tip records, as the resume read it from the registered commit's {@code task.json}
     * — never the carried-forward {@code lastEscalation}. {@code recorded} is the context the same
     * read loaded: its decisions are the ones a {@code Supersedes: #<n>} line may name, and its task
     * id the one an unhonoured line is reported under, minted as tracker text (D8 of
     * add-decision-arbiter). {@code definition} is the task's pipeline, whose rules say which signals a
     * {@code Signal: <name>} line may give (D7 of add-signal-transitions). {@code at} is the instant the caller read from its own time source,
     * never a clock of this class's (FR18 of supervise-daemon-loops-and-embed-dashboard).
     */
    static DecisionBuilder.Answer answerFor(
            TaskState finalState,
            @Nullable RecordedOutcome consumed,
            TaskContext recorded,
            String text,
            PipelineDefinition definition,
            Instant at) {
        EscalationReport report =
                consumed instanceof RecordedOutcome.Escalated(EscalationReport escalated) ? escalated : null;
        return reported(
                recorded.taskId(),
                DecisionBuilder.answering(
                        definition, finalState.position(), report, recorded.decisions(), text, HumanAuthor.TRACKER, at),
                UntrustedText::tracker);
    }

    /**
     * Returns {@code answer} as it is, after one WARN when the reply opens with a line whose
     * directive the decision does not carry: the operator sees the veto or the signal that was not
     * followed, by the task and the line (D8 as amended 2026-12-07, task 5.4a, of add-decision-arbiter;
     * FR10 of add-signal-transitions). The line is the human's text, so it is minted in the family it
     * was captured in and leaves through the log exit, which flattens and bounds it as every other
     * tracker text in a log line. Both reply paths reach it: the {@code take} path through {@link
     * #answerFor}, the {@code run} path from {@link EscalationResume}.
     *
     * @param taskId the task the reply was given for
     * @param answer what {@link DecisionBuilder#answering} made of the reply
     * @param family the mint of the medium the reply came from: {@link UntrustedText#tracker} for a
     *     tracker reply, {@link UntrustedText#operator} for {@code --decision}
     * @return {@code answer}: the decision to record, and the line, which the task run reads at a gate
     */
    static DecisionBuilder.Answer reported(
            String taskId, DecisionBuilder.Answer answer, Function<String, UntrustedText> family) {
        answer.unhonoured().ifPresent(line -> warn(taskId, line, family.apply(line.line())));
        return answer;
    }

    /** The one line of a directive the decision does not carry, each kind under its own code. */
    private static void warn(String taskId, UnhonouredLine line, UntrustedText text) {
        switch (line) {
            case UnhonouredLine.OfSupersede ignored ->
                log.warn(
                        OperatorEvent.SUPERSEDE_LINE_MISTYPED.head()
                                + "resume: the reply for task {} opens with '{}', which is not 'Supersedes: #<n>'"
                                + " naming an earlier decision record, so it is recorded overruling none",
                        taskId,
                        text.forLog());
            case UnhonouredLine.OfSignal ignored ->
                log.warn(
                        OperatorEvent.SIGNAL_LINE_UNHONOURED.head()
                                + "resume: the reply for task {} opens with '{}', which is not '{}' naming a signal a"
                                + " human may give at the task's stage, so it is recorded giving no signal",
                        taskId,
                        text.forLog(),
                        SignalLine.FORM);
        }
    }
}
