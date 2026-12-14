package com.github.oinsio.gnomish.status;

import com.github.oinsio.gnomish.app.DecisionNeededRender;
import com.github.oinsio.gnomish.domain.engine.AttemptRecord;
import com.github.oinsio.gnomish.domain.engine.Decision;
import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.domain.engine.Finding;
import com.github.oinsio.gnomish.domain.engine.Position;
import com.github.oinsio.gnomish.domain.engine.TokenUsage;
import com.github.oinsio.gnomish.domain.engine.UsageFold;
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;

/**
 * Renders a {@link StatusReport} as human-readable English text (task 6.4 of
 * add-manual-run): {@link #renderFull(StatusReport)} produces a multi-line block
 * for the {@code status} subcommand and the runner's after-attempt/final
 * summaries; {@link #renderAttemptSummary(AttemptRecord)} produces a single line
 * per finished attempt. Kept as a separate class from {@link StatusReport}
 * (design D7 "one pure model behind every render"): the model stays plain data,
 * renders live beside it. Line formatting is delegated to {@link StatusLineFormatter}.
 *
 * <p>Implements FR10, UX2, D7 of add-manual-run; UX1 of make-checkpoint-gate-durable; UX4 of
 * define-executor-contract; NFR-O1, UX2 of add-decision-arbiter; FR19, UX6, FR22, UX7 of
 * fix-egress-denial-channel.
 */
public final class StatusTextRenderer {

    private final ReportPlane plane;

    /** A renderer for the operator's terminal — the plane every console caller wants. */
    public StatusTextRenderer() {
        this(ReportPlane.CONSOLE);
    }

    /**
     * A renderer for {@code plane}: the untrusted fields the report quotes take that plane's exit,
     * and the assembled block is published as it stands. A report bound for the tracker is built
     * with {@link ReportPlane#COMMENT} here rather than neutralized again at the write — see that
     * enum for the double-rendering this replaced.
     *
     * @param plane the human plane the rendered block is bound for; never null
     */
    public StatusTextRenderer(ReportPlane plane) {
        this.plane = plane;
    }

    /**
     * Renders {@code report} as a readable multi-line block: task id/title,
     * current stage (or "pipeline complete"), a summary line per attempt,
     * decisions, cumulative totals, last escalation (if any), and last decision
     * (if any).
     *
     * <p>Implements FR10, UX2, D7 of add-manual-run.
     *
     * @param report the report to render; never null
     * @return the rendered text block, ready to print verbatim
     */
    public String renderFull(StatusReport report) {
        return opening(report)
                + DecisionLines.block(report.decisions(), plane)
                + closing(report)
                + lastDecision(report, true);
    }

    /** The lines before the decisions: the task, its stage, the state's attempts, the interrupted round. */
    String opening(StatusReport report) {
        StringBuilder out = new StringBuilder();
        out.append("Task: ")
                .append(report.taskId())
                .append(" — ")
                .append(plane.render(report.title()))
                .append('\n');
        appendStage(out, report);
        appendAttempts(out, report);
        appendInterruptedRound(out, report.interruptedRoundDenials());
        return out.toString();
    }

    /** The lines between the decisions and the last decision: the totals, the last escalation. */
    String closing(StatusReport report) {
        StringBuilder out = new StringBuilder();
        appendTotals(out, report.totals());
        appendEscalation(out, report.lastEscalation());
        return out.toString();
    }

    /**
     * The last decision's line, its text under it when {@code withText}; without, its head names
     * where the text is read — the short form a tracker publication falls back to, the decision
     * being listed above it in full or by number (design D16 of add-decision-arbiter).
     */
    String lastDecision(StatusReport report, boolean withText) {
        Decision decision = report.lastDecision();
        if (decision == null) {
            return "";
        }
        int number = report.decisions().size();
        return withText
                ? "Last decision: " + DecisionLines.last(number, decision, plane) + "\n"
                : "Last decision: #" + number + " (its text: `gnomish status`)\n";
    }

    /**
     * Renders a single line summarizing one finished attempt: its round number,
     * result classification, and a verdict/duration highlight.
     *
     * <p>Implements FR10, UX2, D7 of add-manual-run.
     *
     * @param record the attempt to summarize; never null
     * @return one line, no trailing newline
     */
    public String renderAttemptSummary(AttemptRecord record) {
        return "Round " + record.round() + ": " + StatusLineFormatter.resultLabel(record.result()) + " ("
                + StatusLineFormatter.checkHighlight(record) + ")";
    }

    /**
     * The stage line, naming the position exhaustively: the stage at {@code atStage}, the gate at
     * {@code awaitingApproval} — "awaiting approval after '&lt;stage&gt;'" (UX1 of
     * make-checkpoint-gate-durable) — and "pipeline complete" at {@code pipelineEnd}.
     */
    private static void appendStage(StringBuilder out, StatusReport report) {
        String line =
                switch (report.position()) {
                    case Position.AtStage(String name) -> name;
                    case Position.AwaitingApproval(String stage) -> "awaiting approval after '" + stage + "'";
                    case Position.PipelineEnd() -> "pipeline complete";
                };
        out.append("Stage: ").append(line).append('\n');
    }

    private void appendAttempts(StringBuilder out, StatusReport report) {
        if (report.attempts().isEmpty()) {
            return;
        }
        out.append("Attempts:\n");
        for (AttemptRecord attempt : report.attempts()) {
            out.append("  ").append(renderAttemptSummary(attempt)).append('\n');
            for (String detail : StatusLineFormatter.roundDetailLines(attempt, plane)) {
                out.append("    ").append(detail).append('\n');
            }
            // The consult's denials hang under the decision-needed round it answered, never under
            // the last escalation that copies the same consult, so they are printed once (FR22, UX7
            // of fix-egress-denial-channel).
            for (String consult : StatusLineFormatter.consultLines(attempt, plane)) {
                out.append("    ").append(consult).append('\n');
            }
        }
    }

    /**
     * The task's interrupted-round denials — what a round that was not finished was refused, read
     * from the task's record (FR19, UX6 of fix-egress-denial-channel; design D16) — under their own
     * heading after the attempts, so they read apart from every finished round's denials, each one
     * {@link StatusLineFormatter#denialLine}. A task that holds none renders nothing at all.
     */
    private void appendInterruptedRound(StringBuilder out, List<Denial> denials) {
        if (denials.isEmpty()) {
            return;
        }
        out.append("Interrupted round (not finished):\n");
        appendDenials(out, Denial.findings(denials));
    }

    /**
     * A {@code CannotExecute} escalation's egress denials, in the one denial-line shape a round's
     * own denials take ({@link StatusLineFormatter#denialLine}; FR2, UX2 of
     * fix-denial-attribution-durability) — flush under the escalation line. An empty list renders
     * nothing at all — no heading, no "0 denials" noise.
     */
    private void appendDenials(StringBuilder out, List<Finding> denials) {
        for (Finding denial : denials) {
            out.append("  ")
                    .append(StatusLineFormatter.denialLine(denial, plane))
                    .append('\n');
        }
    }

    /** The snapshot's tokens per model by the one fold, then its rounds and cost in {@link UsageCostWords}' words (UX4). */
    private void appendTotals(StringBuilder out, UsageSnapshot totals) {
        Map<String, TokenUsage> byModel = new TreeMap<>(UsageFold.byModel(totals));
        out.append("Totals: tokensByModel=")
                .append(byModel.isEmpty() ? "unknown" : byModel)
                .append('\n');
        out.append("  rounds folded: ")
                .append(totals.rounds())
                .append("; cost ")
                .append(UsageCostWords.cost(totals.cost()))
                .append('\n');
    }

    private void appendEscalation(StringBuilder out, @Nullable EscalationReport escalation) {
        if (escalation == null) {
            return;
        }
        out.append("Last escalation: ")
                .append(StatusLineFormatter.escalationLine(escalation, plane))
                .append('\n');
        if (escalation instanceof EscalationReport.CannotExecute cannotExecute) {
            // The round that could not execute left no attempt line to hang its denials
            // under, so they hang under the escalation instead — the only place in the
            // render they can appear (FR2, UX1 of fix-denial-attribution-durability).
            appendDenials(out, Denial.findings(cannotExecute.denials()));
        }
        if (escalation instanceof EscalationReport.DecisionNeeded asked) {
            // Which case parked the request, from the escalation render's one owner, without the
            // analysis and the history (NFR-O1, UX2 of add-decision-arbiter; design D17).
            DecisionNeededRender.caseSentence(asked, plane)
                    .lines()
                    .forEach(line -> out.append("  ").append(line).append('\n'));
        }
    }
}
