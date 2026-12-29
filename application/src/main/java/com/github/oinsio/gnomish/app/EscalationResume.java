package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.console.DialogConsole;
import com.github.oinsio.gnomish.app.port.TaskRepository;
import com.github.oinsio.gnomish.app.port.console.ConsoleIO;
import com.github.oinsio.gnomish.domain.engine.Decision;
import com.github.oinsio.gnomish.domain.engine.DecisionBuilder;
import com.github.oinsio.gnomish.domain.engine.HumanAuthor;
import com.github.oinsio.gnomish.domain.engine.RunChange;
import com.github.oinsio.gnomish.domain.engine.RunCommand;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import com.github.oinsio.gnomish.domain.engine.TaskOutcome;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.time.InstantSource;
import org.jspecify.annotations.Nullable;

/**
 * The one place a {@code run} resume decision becomes a {@link RunnerOutcomeLoop.Resumption}
 * (design D2, D7 of make-run-headless): the operator's {@code --decision}, or its absence, meets
 * the recorded {@code Escalated} outcome here and nowhere else. A decision is built (author {@code
 * operator}, the current stage, now) and handed to the task repository as {@code ReturnWithReply};
 * no decision is handed over as {@code ReturnWithoutReply} — an infrastructure fix needs no message
 * (FR3, FR4; FR6 of model-task-run-aggregate). The task run decides what the return changes, inside
 * the write (design D8, D17 as amended, of model-task-run-aggregate): an applied return lands the
 * decision commit or the resumed commit before the engine runs, never a reset held in memory (FR7
 * of make-checkpoint-gate-durable). A return the run answers {@code StillAsked} — a question or a
 * stopped transition returned without a decision — lands nothing: the report is restated on the
 * console after the task's decisions (D17 of add-decision-arbiter), a stopped transition's with the
 * {@code Signal:} lines a human may give at its stage (D11 of add-signal-transitions), then its
 * return-path line, and {@link
 * DecisionRequiredException} leaves the process at exit 10, no attempt burned (FR4). No kind of
 * escalation is told apart here: a {@code PipelineMismatch} is returned as any escalation that asks
 * no question, and the engine then judges the law again (D25 of add-signal-transitions).
 *
 * <p>There is no console to ask: the decision is a parameter, which is what keeps this the single
 * owner — the console is held for the restatement only. The consumers are the two resume
 * continuations, {@link GitResumeContinuation#resumeEscalated} and {@link
 * ContainerResumeOutcomes#resumeEscalated}; the prompt-driven predecessor they used to share was
 * deleted with their switch. {@code take}'s return goes through {@code TakeDecisionResume}: its
 * decision arrives as a tracker reply under an acknowledge protocol, not as a flag.
 *
 * <p>Implements FR3, FR4 of make-run-headless; FR7 of make-checkpoint-gate-durable; FR8 of
 * add-decision-arbiter; FR9, FR14 of model-task-run-aggregate; FR7, FR10, FR15 of
 * add-signal-transitions.
 */
public final class EscalationResume {

    private final DialogConsole console;
    private final InstantSource clock;
    private final TerminalOutcomeRender.ReturnPath returnPath;

    /**
     * @param console the console owner the restated question is printed through; never read
     * @param clock the time source stamped on every appended {@link Decision}; never null
     * @param returnPath where the task resumes from, named by the restatement; never null — a
     *     resume always has a branch
     */
    EscalationResume(DialogConsole console, InstantSource clock, TerminalOutcomeRender.ReturnPath returnPath) {
        this.console = console;
        this.clock = clock;
        this.returnPath = returnPath;
    }

    /**
     * Applies the return of a recorded escalation and gives what the engine continues with: the
     * context and state of the run the write applied (design D17 as amended of
     * model-task-run-aggregate). The return is one lifecycle commit, landed through {@code
     * repository} before the engine runs; the container continuation settles its kept box only
     * after it (design D20).
     *
     * <p>Implements FR3, FR4 of make-run-headless; FR7, FR8 of make-checkpoint-gate-durable.
     *
     * @param repository the medium's lifecycle writer; never null
     * @param escalated the recorded escalated outcome, carrying the task context it was produced
     *     from (the branch's, on this resume path; D15 of add-decision-arbiter); never null
     * @param decision the operator's {@code --decision}, or {@code null} when none was given
     * @param definition the task's pinned pipeline, whose rule a reply's signal follows (design D7
     *     of add-signal-transitions); never null
     * @return the context — decision appended when one was given — and the state of the applied run
     * @throws DecisionRequiredException when the run still asks its question, after the question
     *     has been restated on the console; nothing was written
     * @throws com.github.oinsio.gnomish.app.port.ResumedWriteRefusedException when the tip no
     *     longer records the outcome; nothing was written
     */
    RunnerOutcomeLoop.Resumption resume(
            TaskRepository repository,
            TaskOutcome.Escalated escalated,
            @Nullable String decision,
            PipelineDefinition definition) {
        var context = escalated.finalContext();
        RunCommand command = decision == null
                ? new RunCommand.ReturnWithoutReply()
                : new RunCommand.ReturnWithReply(answerOf(context, escalated, decision, definition), definition);
        return switch (repository.apply(context.taskId(), command)) {
            case RunChange.Applied(var run) -> {
                HumanTransition.announce(escalated.finalState(), run);
                yield new RunnerOutcomeLoop.Resumption(run.context(), run.state());
            }
            case RunChange.StillAsked(var asking) -> {
                console.print(TerminalOutcomeRender.withDecisions(
                                context.decisions(),
                                TerminalOutcomeRender.escalated(
                                        asking, escalated.finalState().position(), definition, returnPath))
                        + ConsoleIO.LINE_END);
                throw new DecisionRequiredException(escalated, returnPath);
            }
            case RunChange.Unchanged ignored ->
                throw new IllegalStateException("a return of task " + context.taskId() + " changed nothing");
            case RunChange.Mismatched ignored ->
                throw new IllegalStateException(
                        "the return of task " + context.taskId() + " met a gate, which this return never opens");
            case RunChange.Refused(var refusal) ->
                throw new IllegalStateException("the repository returned the refusal " + refusal + " of task "
                        + context.taskId() + " instead of throwing it");
        };
    }

    /**
     * The answer, a {@link Decision} and what is reported of the reply's first line, the one builder, {@link DecisionBuilder#answering}, makes of
     * {@code decision} — authored {@link HumanAuthor#OPERATOR}, {@code time} from {@link #clock}, scoped to the
     * stage the parked position names, and recording the question and options of the consumed
     * report when it is a decision request (design D4 as amended, D8 of extract-agent-round-runner).
     * The builder is handed {@code context}'s decisions — the ones the branch records, which the
     * write appends the decision to — so a {@code Supersedes: #<n>} line is judged against them, and
     * {@code definition}, whose rules say which signals a {@code Signal: <name>} line may give. A line
     * the decision does not honour is reported, minted as operator text, under {@code context}'s task
     * (D8 of add-decision-arbiter; D7 of add-signal-transitions).
     */
    private DecisionBuilder.Answer answerOf(
            TaskContext context, TaskOutcome.Escalated escalated, String decision, PipelineDefinition definition) {
        return ResumeDecisionCommit.reported(
                context.taskId(),
                DecisionBuilder.answering(
                        definition,
                        escalated.finalState().position(),
                        escalated.report(),
                        context.decisions(),
                        decision,
                        HumanAuthor.OPERATOR,
                        clock.instant()),
                UntrustedText::operator);
    }
}
