package com.github.oinsio.gnomish.status;

import com.github.oinsio.gnomish.app.DecisionNeededRender;
import com.github.oinsio.gnomish.domain.engine.AttemptRecord;
import com.github.oinsio.gnomish.domain.engine.Decision;
import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.domain.engine.Position;
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot;
import org.jspecify.annotations.Nullable;

/**
 * Renders a {@link StatusReport} as human-readable English text (task 6.4 of
 * add-manual-run): {@link #renderFull(StatusReport)} produces a multi-line block
 * for the {@code status} subcommand and the runner's after-attempt/final
 * summaries; {@link #renderAttemptSummary(AttemptRecord)} produces a single line
 * per finished attempt. Kept as a separate class from {@link StatusReport}
 * (design D7 "one pure model behind every render"): the model stays plain data,
 * renders live beside it. Line formatting is delegated to {@link StatusLineFormatter}, a denial's to {@link DenialLines}.
 *
 * <p>Implements FR10, UX2, D7 of add-manual-run; UX1 of make-checkpoint-gate-durable; UX4 of
 * define-executor-contract; NFR-O1, UX2 of add-decision-arbiter; FR19, UX6, FR22, UX7 of
 * fix-egress-denial-channel; FR13 of fix-untruthful-operator-reports; FR16, UX4 of
 * add-signal-transitions.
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
     * current stage (or "pipeline complete"), the visit, the law and the transitions
     * ({@link StandingLines}), a summary line per attempt,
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

    /** The lines before the decisions: the task, its stage, its visit, law and transitions, the state's attempts, the interrupted round. */
    String opening(StatusReport report) {
        StringBuilder out = new StringBuilder();
        out.append("Task: ")
                .append(report.taskId())
                .append(" — ")
                .append(plane.render(report.title()))
                .append('\n');
        appendStage(out, report);
        if (report.currentStage() != null) {
            // No stage is visited at the pipeline's end; the JSON document says the same by a null currentStage.
            out.append(StandingLines.visit(report.visit(), plane));
        }
        out.append(StandingLines.of(report.standing(), plane));
        appendAttempts(out, report);
        // What a round that was not finished was refused, apart from every finished round's (FR19, UX6).
        out.append(DenialLines.interruptedRound(report.interruptedRoundDenials(), plane));
        return out.toString();
    }

    /** The lines between the decisions and the last decision: the totals, the last escalation. */
    private String closing(StatusReport report) {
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
     * make-checkpoint-gate-durable) — and "pipeline complete" at {@code pipelineEnd}. A stage name
     * is read back from the task branch, so it leaves through the plane's one-line rendering.
     */
    private void appendStage(StringBuilder out, StatusReport report) {
        String line =
                switch (report.position()) {
                    case Position.AtStage(String name) -> plane.line(name);
                    case Position.AwaitingApproval(String stage) ->
                        "awaiting approval after '" + plane.line(stage) + "'";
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
            for (String consult : DenialLines.ofConsult(attempt, plane)) {
                out.append("    ").append(consult).append('\n');
            }
        }
    }

    /** The totals line in the summary line's words, from the one text form of usage (FR13, design D9). */
    private static void appendTotals(StringBuilder out, UsageSnapshot totals) {
        out.append(UsageText.totals(totals)).append('\n');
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
            out.append(DenialLines.indented(cannotExecute.denials(), plane));
        }
        if (escalation instanceof EscalationReport.TransitionStopped stopped) {
            // FR14 of add-signal-transitions: what the rule keeps finding, under the reason it stopped for.
            out.append(RepeatedFindingLines.of(stopped, "  repeated finding: ", plane));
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
