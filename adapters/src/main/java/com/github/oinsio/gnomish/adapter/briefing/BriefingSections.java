package com.github.oinsio.gnomish.adapter.briefing;

import com.github.oinsio.gnomish.domain.engine.CheckResult;
import com.github.oinsio.gnomish.domain.engine.Decision;
import com.github.oinsio.gnomish.domain.engine.DecisionsInScope;
import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.domain.engine.Finding;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import com.github.oinsio.gnomish.domain.engine.Verdict;
import com.github.oinsio.gnomish.domain.pipeline.ArtifactInput;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;

/**
 * Composable, pure-formatting briefing sections (FR14, D8 of
 * add-agent-executor): each method renders exactly one section into a shared
 * {@link StringBuilder}, taking only the pre-read data it needs — no coupling
 * to {@code StageExecutor.Request} or to file I/O. Callers pick and stitch
 * the subset they need: the stage round prompt uses all five via {@link
 * #renderExecutorBriefing}; the judge prompt uses goal, decisions, criteria
 * and the verdict instruction, without prior-attempt feedback or input
 * artifacts.
 *
 * <p>Implements FR14 of add-agent-executor; FR4 of remove-interactive-console; FR9 of
 * extract-agent-round-runner; FR9 of add-decision-arbiter.
 * The logic itself carries forward FR3 of add-manual-run.
 */
public final class BriefingSections {

    private BriefingSections() {}

    /**
     * Renders the executor briefing: task goal, input artifacts,
     * prior-attempt feedback, decisions, and the control-file section, in
     * that order. A convenience for the common five-section case; callers
     * needing a different subset (e.g. the judge) compose the individual
     * {@code render*} methods directly instead.
     *
     * <p>Implements FR14 of add-agent-executor.
     *
     * @param out the buffer to append into
     * @param context the task context (goal, decisions)
     * @param stage the name of the stage the round is for, which decides the decisions the
     *     briefing carries ({@link DecisionsInScope}, FR9 of add-decision-arbiter)
     * @param inputs the stage's declared input artifacts
     * @param feedback prior-attempt check results, empty on the first attempt
     * @param instructionsRef the control-file reference, for the section header
     * @param controlFileContent the control file's content, or a caller-chosen
     *     placeholder string when it could not be read
     */
    public static void renderExecutorBriefing(
            StringBuilder out,
            TaskContext context,
            String stage,
            List<ArtifactInput> inputs,
            List<CheckResult> feedback,
            String instructionsRef,
            String controlFileContent) {
        renderTaskGoal(out, context);
        renderInputArtifacts(out, inputs);
        renderFeedback(out, feedback);
        renderDecisions(out, DecisionsInScope.of(context, stage));
        renderControlFile(out, instructionsRef, controlFileContent);
    }

    /** Renders the task-goal section: title and, when non-empty, body. */
    public static void renderTaskGoal(StringBuilder out, TaskContext context) {
        out.append("=== Task goal ===\n");
        // The console exit, not the log one: the briefing is prose a reader works from, so its
        // line structure and length are kept and only control sequences become visible — benign
        // text passes through byte for byte (design D6 of type-untrusted-text).
        out.append(context.title().forConsole()).append('\n');
        if (!context.body().isBlank()) {
            out.append(context.body().forConsole()).append('\n');
        }
        out.append('\n');
    }

    /** Renders the input-artifacts section, symbolically by kind and producer id. */
    public static void renderInputArtifacts(StringBuilder out, List<ArtifactInput> inputs) {
        out.append("=== Input artifacts ===\n");
        if (inputs.isEmpty()) {
            out.append("(none)\n");
        } else {
            for (ArtifactInput input : inputs) {
                out.append("- ").append(describe(input)).append('\n');
            }
        }
        out.append('\n');
    }

    private static String describe(ArtifactInput input) {
        return switch (input) {
            case ArtifactInput.Internal internal -> "internal: produced by " + internal.producerOutputId();
            case ArtifactInput.Source ignored -> "source: arrives with the task's working copy";
        };
    }

    /** Renders the prior-attempt-feedback section from the previous round's check results. */
    public static void renderFeedback(StringBuilder out, List<CheckResult> feedback) {
        out.append("=== Prior-attempt feedback ===\n");
        if (feedback.isEmpty()) {
            out.append("(none)\n");
        } else {
            for (CheckResult result : feedback) {
                out.append("- ")
                        .append(result.checkRef().label())
                        .append(": ")
                        .append(describe(result.verdict()))
                        .append('\n');
            }
        }
        out.append('\n');
    }

    private static String describe(Verdict verdict) {
        return switch (verdict) {
            case Verdict.Pass ignored -> "passed";
            case Verdict.Fail fail -> "failed" + describeFindings(fail.findings());
            case Verdict.CannotVerify cannotVerify -> "cannot verify: " + cannotVerify.reason();
        };
    }

    private static String describeFindings(List<Finding> findings) {
        if (findings.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Finding finding : findings) {
            sb.append("\n    * ").append(finding.message());
        }
        return sb.toString();
    }

    /**
     * Renders the decisions section, the one renderer of a task's decisions for the stage round
     * prompt and the judge prompt: a decision that answers a decision request as its question, its
     * options and the reply; any other as author (or "unattributed") and body (FR9 of
     * extract-agent-round-runner). The question and the options leave their carriers through the
     * console exit, as the task goal does.
     *
     * <p>It takes the decisions of one stage only, never the task's raw list: which records a
     * prompt carries — in scope, not superseded — is decided once, by {@link DecisionsInScope}
     * (design D8 of add-decision-arbiter as amended 2026-12-07; FR9). Each kept record is rendered
     * verbatim and uninterpreted, as one list item under the section's heading.
     */
    public static void renderDecisions(StringBuilder out, DecisionsInScope decisions) {
        out.append("=== Decisions ===\n");
        if (decisions.records().isEmpty()) {
            out.append("(none)\n");
        } else {
            for (Decision decision : decisions.records()) {
                renderDecision(out, decision);
            }
        }
        out.append('\n');
    }

    private static void renderDecision(StringBuilder out, Decision decision) {
        String author = decision.author() != null ? decision.author() : "unattributed";
        EscalationReport.DecisionNeeded asked = decision.answers();
        if (asked == null) {
            out.append("- ").append(author).append(": ").append(decision.body()).append('\n');
            return;
        }
        out.append("- question: ").append(asked.question().forConsole()).append('\n');
        if (asked.options().isEmpty()) {
            out.append("  options: (none, an open question)\n");
        } else {
            out.append("  options:\n");
            for (UntrustedText option : asked.options()) {
                out.append("    * ").append(option.forConsole()).append('\n');
            }
        }
        out.append("  reply (")
                .append(author)
                .append("): ")
                .append(decision.body())
                .append('\n');
    }

    /**
     * Renders the control-file section under its {@code === Control file (ref)
     * ===} header. {@code content} is whatever the caller decided to hand in —
     * the real file text, or a placeholder string of the caller's own wording
     * when the file could not be read; this method renders it verbatim and has
     * no opinion on placeholder policy (D8 of add-agent-executor: reading and
     * failure-reaction stay with each adapter).
     */
    public static void renderControlFile(StringBuilder out, String instructionsRef, String content) {
        out.append("=== Control file (").append(instructionsRef).append(") ===\n");
        out.append(content).append('\n');
    }
}
