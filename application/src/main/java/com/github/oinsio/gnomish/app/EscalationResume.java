package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.console.DialogConsole;
import com.github.oinsio.gnomish.app.port.TaskRepository;
import com.github.oinsio.gnomish.app.port.console.ConsoleIO;
import com.github.oinsio.gnomish.domain.engine.Decision;
import com.github.oinsio.gnomish.domain.engine.DecisionBuilder;
import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.domain.engine.HumanAuthor;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import com.github.oinsio.gnomish.domain.engine.TaskOutcome;
import com.github.oinsio.gnomish.status.ReportPlane;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.time.InstantSource;
import org.jspecify.annotations.Nullable;

/**
 * The one place a {@code run} resume decision becomes a {@link RunnerOutcomeLoop.Resumption}
 * (design D2, D7 of make-run-headless): the operator's {@code --decision}, or its absence, meets
 * the recorded {@code Escalated} outcome here and nowhere else. A decision is appended to the task
 * context (author {@code operator}, the current stage, now) and the state goes through the decision
 * transition, {@link com.github.oinsio.gnomish.domain.engine.TaskState#decided}; no decision goes
 * through the resume transition, {@link com.github.oinsio.gnomish.domain.engine.TaskState#resumed}
 * — an infrastructure fix needs no message (FR3, FR4; FR6 of model-task-run-aggregate). Either way
 * {@link #land} writes the result before the engine runs: the decision commit, or the resumed
 * commit — never a reset held in memory (FR7 of make-checkpoint-gate-durable). A {@code
 * DecisionNeeded} report resumed without a decision is refused: the question is restated on the
 * console after the task's decisions (D17 of add-decision-arbiter) and with its return-path line and {@link DecisionRequiredException} leaves the process at
 * exit 10, no attempt burned, nothing written (FR4). A {@code PipelineMismatch} cannot be resumed
 * at all and is an {@link InternalErrorException}, as the in-process loop treats it.
 *
 * <p>There is no console to ask: the decision is a parameter, which is what keeps this the single
 * owner — the console is held for the restatement only. The consumers are the two resume
 * continuations, {@link GitResumeContinuation#resumeEscalated} and {@link
 * ContainerResumeOutcomes#resumeEscalated}; the prompt-driven predecessor they used to share was
 * deleted with their switch. {@code TakeDecisionResume} keeps its own reset: {@code take}'s decision
 * arrives as a tracker reply under an acknowledge protocol, not as a flag.
 *
 * <p>Implements FR3, FR4 of make-run-headless; FR7 of make-checkpoint-gate-durable; FR8 of add-decision-arbiter.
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
     * Resolves a recorded escalation into what the engine continues with.
     *
     * <p>Implements FR3, FR4 of make-run-headless.
     *
     * @param escalated the recorded escalated outcome, carrying the task context it was produced
     *     from (the branch's, on this resume path; D15 of add-decision-arbiter); never null
     * @param decision the operator's {@code --decision}, or {@code null} when none was given
     * @return the context — decision appended when one was given — and the attempts-reset state
     * @throws DecisionRequiredException for a {@code DecisionNeeded} report and no decision, after
     *     the question has been restated on the console
     * @throws InternalErrorException for a {@code PipelineMismatch}, which no decision can resume
     */
    RunnerOutcomeLoop.Resumption decide(TaskOutcome.Escalated escalated, @Nullable String decision) {
        var context = escalated.finalContext();
        EscalationReport report = escalated.report();
        if (report instanceof EscalationReport.PipelineMismatch) {
            throw new InternalErrorException(TerminalOutcomeRender.renderEscalation(report, ReportPlane.CONSOLE));
        }
        if (decision == null && report instanceof EscalationReport.DecisionNeeded) {
            console.print(TerminalOutcomeRender.withDecisions(
                            context.decisions(), TerminalOutcomeRender.escalated(report, returnPath))
                    + ConsoleIO.LINE_END);
            throw new DecisionRequiredException(escalated, returnPath);
        }
        var finalState = escalated.finalState();
        if (decision == null) {
            return new RunnerOutcomeLoop.Resumption(context, finalState.resumed());
        }
        return new RunnerOutcomeLoop.Resumption(appendDecision(context, escalated, decision), finalState.decided());
    }

    /**
     * Lands what {@link #decide} resolved as the one lifecycle commit before the engine runs (FR4,
     * FR7, design D4 of make-checkpoint-gate-durable): a decision through {@link
     * TaskRepository#appendDecision} — the decision, the attempts reset and the cleared outcome in
     * one commit — and no decision through {@link TaskRepository#resumeFrom}, the reset and the
     * cleared outcome in one commit, so the budget a resume grants is granted once and never lives
     * in memory alone. The two {@code run} continuations call it after {@link #decide}, the
     * container one after disposing its kept box.
     *
     * <p>Implements FR3 of make-run-headless; FR7, FR8 of make-checkpoint-gate-durable.
     *
     * @param repository the medium's lifecycle writer; never null
     * @param taskId the resumed task, as the branch records it
     * @param resumption what {@link #decide} returned for {@code decision}
     * @param decision the operator's {@code --decision}, or {@code null} when none was given
     */
    static void land(
            TaskRepository repository,
            String taskId,
            RunnerOutcomeLoop.Resumption resumption,
            @Nullable String decision) {
        if (decision != null) {
            repository.appendDecision(taskId, resumption.context().decisions().getLast(), resumption.state());
        } else {
            repository.resumeFrom(taskId, resumption.state());
        }
    }

    /**
     * Appends the {@link Decision} the one builder, {@link DecisionBuilder#answering}, makes of
     * {@code decision} — authored {@link HumanAuthor#OPERATOR}, {@code time} from {@link #clock}, scoped to the
     * stage the parked position names, and recording the question and options of the consumed
     * report when it is a decision request (design D4 as amended, D8 of extract-agent-round-runner).
     * The builder is handed {@code context}'s decisions — the ones the branch records, which the
     * decision is appended to — so a {@code Supersedes: #<n>} line is judged against them, and a
     * mistyped line is reported, minted as operator text, under {@code context}'s task (D8 of
     * add-decision-arbiter).
     */
    private TaskContext appendDecision(TaskContext context, TaskOutcome.Escalated escalated, String decision) {
        Decision appended = ResumeDecisionCommit.reported(
                context.taskId(),
                DecisionBuilder.answering(
                        escalated.finalState().position(),
                        escalated.report(),
                        context.decisions(),
                        decision,
                        HumanAuthor.OPERATOR,
                        clock.instant()),
                UntrustedText::operator);
        return ResumeDecisionCommit.appendTo(context, appended);
    }
}
