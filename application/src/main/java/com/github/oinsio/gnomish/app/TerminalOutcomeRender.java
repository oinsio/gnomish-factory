package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.domain.engine.Decision;
import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.domain.engine.MismatchCause;
import com.github.oinsio.gnomish.domain.engine.Position;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.status.DecisionLines;
import com.github.oinsio.gnomish.status.ReportPlane;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * The one render of a task that stopped and of how to continue it (design D3 of
 * make-run-headless): the escalation report, the manual-checkpoint sentence, and the return-path
 * line naming the {@code gnomish run --resume} command. {@code run}'s in-process loop and both
 * resume continuations print the stop renders; {@code take}'s pause park and its outcome mapper
 * embed {@link #checkpointLine} in their tracker reports, and every {@code take} escalation park
 * renders through {@link #renderEscalation}. Before this class the checkpoint sentence was spelled
 * in five production files; {@code TerminalRenderOwnerSpec} keeps it, and the return-path prefix,
 * in this one.
 *
 * <p>Implements FR1, FR2, FR8 of make-run-headless.
 */
public final class TerminalOutcomeRender {

    /** The head of every return-path line; a gate keeps it spelled here alone. */
    static final String RETURN_PATH_PREFIX = "To continue: gnomish run --dir=";

    /** A value that reads the same to a POSIX shell unquoted. */
    private static final Pattern SHELL_SAFE = Pattern.compile("[A-Za-z0-9_./:@%+=,-]+");

    private TerminalOutcomeRender() {}

    /**
     * The stop render of an escalation, fresh or restated to a returned task that still has no answer:
     * the report on the console plane, for a stopped transition the {@code Signal:} lines a human may
     * give at its stage, read from {@code definition} (design D11 of add-signal-transitions), then,
     * when the task can be resumed, the return-path line with {@code --decision} as an optional suffix.
     *
     * <p>Implements FR1, FR8 of make-run-headless; FR7 of add-signal-transitions.
     *
     * @param report the escalation to render; never null
     * @param position where the task stopped, whose stage a question was asked at; never null
     * @param definition the task's pipeline, whose rules name the signals; never null
     * @param returnPath where the task resumes from, or {@code null} in in-place mode, which has no
     *     branch to resume from
     * @return the rendered block; never blank
     */
    public static String escalated(
            EscalationReport report,
            Position position,
            PipelineDefinition definition,
            @Nullable ReturnPath returnPath) {
        String rendered = renderEscalation(report, ReportPlane.CONSOLE) + humanSignals(report, position, definition);
        return returnPath == null ? rendered : rendered + "\n" + returnPath.line();
    }

    /**
     * The {@code Signal:} lines a human may give where {@code report} stopped, opened by a line
     * break: {@link TransitionStoppedRender#signals} for a stopped transition; for a question the gnome
     * asked, the same lines at the stage it was asked at ({@link TransitionStoppedRender#signalLines}),
     * and nothing where no rule of the stage takes a human's signal; for a pipeline mismatch at a gate,
     * the same lines at the gate's stage, since a reply that gives one opens the gate while the law
     * still lacks what the gate rests on (design D25). Nothing for any other report: a mismatch at a
     * stage and the other kinds ask for no signal (FR9, FR15, UX3 of add-signal-transitions).
     *
     * @param report the escalation; never null
     * @param position where the task stopped: the stage a question was asked at, or the gate; never null
     * @param definition the task's pipeline; never null
     * @return the lines, or the empty string; never null
     */
    static String humanSignals(EscalationReport report, Position position, PipelineDefinition definition) {
        return switch (report) {
            case EscalationReport.TransitionStopped stopped ->
                "\n" + TransitionStoppedRender.signals(stopped, definition);
            case EscalationReport.DecisionNeeded ignored
            when position instanceof Position.AtStage(var stage) -> signalsAt(stage, definition);
            case EscalationReport.PipelineMismatch ignored
            when position instanceof Position.AwaitingApproval(var gate) -> signalsAt(gate, definition);
            default -> "";
        };
    }

    private static String signalsAt(String stage, PipelineDefinition definition) {
        String lines = TransitionStoppedRender.signalLines(definition.findStage(stage));
        return lines.isEmpty() ? "" : "\n" + lines;
    }

    /**
     * The stop render of a {@code Paused} outcome: the checkpoint sentence, the {@code Signal:} lines a
     * human may give at the stage, then, when the task can be resumed, the return-path line. In
     * in-place mode no reply is ever read, so the signals are left out with the line.
     *
     * <p>Implements FR2, FR8 of make-run-headless; FR10 of add-signal-transitions.
     *
     * @param passedStage the stage whose pass reached the checkpoint; never null
     * @param definition the task's pipeline, whose rules name the signals; never null
     * @param returnPath where the task resumes from, or {@code null} in in-place mode
     * @return the rendered block; never blank
     */
    public static String paused(String passedStage, PipelineDefinition definition, @Nullable ReturnPath returnPath) {
        String checkpoint = checkpointLine(passedStage);
        if (returnPath == null) {
            return checkpoint;
        }
        String signals = TransitionStoppedRender.signalLines(definition.findStage(passedStage));
        return checkpoint + "\n" + (signals.isEmpty() ? "" : signals + "\n") + returnPath.line();
    }

    /**
     * A stopped {@code run}'s terminal text: the task's {@code Decisions:} block on the console plane —
     * the status render's own block, nothing when the task has no decision — then {@code stop}, so the
     * run still ends with its return path (design D17 of add-decision-arbiter).
     *
     * <p>Implements FR8, FR9 of add-decision-arbiter.
     *
     * @param decisions the task's decisions, from the outcome's final context (D15); never null
     * @param stop the stop render, {@link #escalated} or {@link #paused}; never null
     * @return the block followed by {@code stop}; never null
     */
    public static String withDecisions(List<Decision> decisions, String stop) {
        return DecisionLines.block(decisions, ReportPlane.CONSOLE) + stop;
    }

    /**
     * The manual-checkpoint sentence, alone — what {@code take}'s park reports carry, beside a
     * tracker return path of their own. It names the gate the way {@code status} does, so a task
     * waiting at a gate reads the same in the {@code run} stop render, the {@code take} park report
     * and the status report.
     *
     * <p>Implements FR8 of make-run-headless; UX1 of make-checkpoint-gate-durable.
     *
     * @param passedStage the stage whose pass reached the checkpoint; never null
     * @return {@code Stage '<stage>' passed. Awaiting approval.}
     */
    public static String checkpointLine(String passedStage) {
        return "Stage '" + passedStage + "' passed. Awaiting approval.";
    }

    /**
     * Renders every {@link EscalationReport} variant as a distinct, kind-specific English text block
     * by an exhaustive switch — no {@code default} arm — so a new variant fails to compile here until
     * its render is added (FR9 of add-manual-run). Every field it renders is untrusted text — a
     * check's label from the target repository's manifest, a judge's message, a command's output
     * tail, a stage name another instance recorded, an executor's failure cause — so each leaves its
     * carrier through the {@code plane} the caller is bound for (FR15 of add-sandbox-core; design D6,
     * D7 of type-untrusted-text). The attempt limit is the one component that is a number.
     *
     * <p>The plane is the caller's to choose: the console render goes to the operator's terminal,
     * where the comment plane's zero-width mention breaks and tilde fences are noise; the {@code
     * take} parks publish to the tracker, where those same devices are the neutralization. An arm
     * whose report is the factory's heading over <em>one</em> capture ({@code PipelineMismatch},
     * {@code CannotExecute}) takes {@link ReportPlane#block}, since that block really is machine
     * output; an arm that interleaves prose with several captures ({@code DecisionNeeded}, {@code
     * CannotVerify}) takes {@link ReportPlane#render} field by field (design D6 of
     * type-untrusted-text, revised 2026-09-19). A question the gnome asked renders through {@link
     * DecisionNeededRender}: the question, its options and what the stage's arbiter made of it — none
     * configured, could not decide, could not be consulted, or its cap spent with the consult history
     * (UX2 of add-decision-arbiter). A stopped transition renders through {@link
     * TransitionStoppedRender}: the rule, the reason, the limit, the findings that repeat and the
     * transitions since the last human act (design D10, D11 of add-signal-transitions).
     *
     * <p>The only render of an escalation anywhere — never the record's own {@code toString}, which
     * would put {@code CannotVerify[check=..., details=...]} in front of a human, unfenced (FR7,
     * design D8 of harden-untrusted-text-sinks). Moved here from the retired resume dialog (design D3
     * of make-run-headless).
     *
     * <p>Implements FR9, D8 of add-manual-run; FR15 of add-sandbox-core; D6 of type-untrusted-text; UX2 of
     * add-decision-arbiter.
     *
     * @param report the escalation reason to render; never null
     * @param plane the human plane this render is bound for; never null
     * @return the rendered text block; never null, never blank
     */
    public static String renderEscalation(EscalationReport report, ReportPlane plane) {
        return switch (report) {
            case EscalationReport.AttemptsExhausted attemptsExhausted ->
                "Attempt limit (" + attemptsExhausted.limit() + ") reached — every attempt failed quality.";
            case EscalationReport.DecisionNeeded decisionNeeded ->
                DecisionNeededRender.head(decisionNeeded, plane) + DecisionNeededRender.history(decisionNeeded, plane);
            case EscalationReport.CannotVerify cannotVerify ->
                "Could not verify a check named:\n"
                        + plane.render(cannotVerify.check().label()) + "\nReason:\n"
                        + plane.render(cannotVerify.reason()) + "\nDetails:\n"
                        + plane.render(cannotVerify.details());
            case EscalationReport.PipelineMismatch pipelineMismatch ->
                switch (pipelineMismatch.cause()) {
                    case MismatchCause.StaleStage stale ->
                        "A stage this task recorded is no longer defined in the pipeline:\n"
                                + plane.block(stale.stage());
                    case MismatchCause.ExecutorVersion changed ->
                        "An executor's describe version changed since this task pinned it. Executor:\n"
                                + plane.render(changed.executor()) + "\nRecorded version:\n"
                                + plane.render(changed.recorded()) + "\nCurrent version:\n"
                                + plane.render(changed.current());
                    case MismatchCause.RuleGone gone ->
                        "The pipeline no longer holds the rule of a signal this task recorded:\n"
                                + TransitionStoppedRender.rule(gone.rule(), plane);
                };
            case EscalationReport.CannotExecute cannotExecute ->
                "Executor infrastructure failure:\n" + plane.block(cannotExecute.cause());
            case EscalationReport.BudgetExhausted budgetExhausted ->
                "A bound of the stage was reached — the executor stopped at its budget:\n"
                        + plane.block(budgetExhausted.bound());
            case EscalationReport.TransitionStopped stopped -> TransitionStoppedRender.head(stopped, plane);
        };
    }

    /**
     * Where a stopped {@code run} task continues from: the {@code --dir} clone and the task id the
     * return-path line names.
     *
     * <p>Implements FR1, FR2, NFR-O1 of make-run-headless.
     *
     * @param dir the {@code --dir} clone the resume runs in; never null
     * @param taskId the task to resume; never blank
     */
    public record ReturnPath(Path dir, String taskId) {

        /**
         * The return-path line: {@code To continue: gnomish run --dir=<dir> --resume=<task>}, with
         * {@code [--decision="..."]} appended, since every stop takes a decision: an escalation and a
         * checkpoint alike. Every value is joined to
         * its flag by {@code =}: the CLI's option parser reads {@code --dir <dir>} as a {@code --dir}
         * without a value and refuses it (task 4.5 of make-run-headless). A value a shell would
         * split or expand is single-quoted after the {@code =} ({@code --dir='/a b'}), which a POSIX
         * shell still reads as one argument, so the line pastes as printed. That covers the task id
         * too: on a resume it is read back from the branch's {@code task.json}, where no {@code
         * --task-id} format check ever applied.
         *
         * @return the line, without a trailing line break
         */
        public String line() {
            return RETURN_PATH_PREFIX + shellWord(dir.toString()) + " --resume=" + shellWord(taskId)
                    + " [--decision=\"...\"]";
        }

        private static String shellWord(String word) {
            if (SHELL_SAFE.matcher(word).matches()) {
                return word;
            }
            return "'" + word.replace("'", "'\\''") + "'";
        }
    }
}
