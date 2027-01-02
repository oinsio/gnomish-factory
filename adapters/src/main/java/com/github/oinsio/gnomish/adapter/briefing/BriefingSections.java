package com.github.oinsio.gnomish.adapter.briefing;

import com.github.oinsio.gnomish.domain.engine.CheckResult;
import com.github.oinsio.gnomish.domain.engine.ConsultOption;
import com.github.oinsio.gnomish.domain.engine.Decision;
import com.github.oinsio.gnomish.domain.engine.DecisionsInScope;
import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import com.github.oinsio.gnomish.domain.engine.Verdict;
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor;
import com.github.oinsio.gnomish.domain.pipeline.ArtifactInput;
import java.util.List;

/**
 * Composable, pure-formatting briefing sections (FR14, D8 of
 * add-agent-executor): each section method renders exactly one section into a
 * shared {@link StringBuilder}, taking only the pre-read data it needs, and
 * reads no file. Callers pick and stitch the subset they need: the stage round
 * prompt takes them all from its request via {@link #renderExecutorBriefing};
 * the judge prompt uses goal, decisions, criteria and the verdict instruction,
 * without prior-attempt feedback, input artifacts or the entry reason.
 *
 * <p>Implements FR14 of add-agent-executor; FR4 of remove-interactive-console; FR9 of
 * extract-agent-round-runner; FR9 of add-decision-arbiter; FR12 of add-signal-transitions.
 * The logic itself carries forward FR3 of add-manual-run.
 */
public final class BriefingSections {

    private BriefingSections() {}

    /**
     * Renders the executor briefing of one stage round: task goal, why the stage runs when a signal
     * sent the task to it, input artifacts, prior-attempt feedback, decisions, and the control-file
     * section, in that order. It is the one reader of the request's entry explanation (design D13, D16
     * of add-signal-transitions). Callers needing a different subset (e.g. the judge) compose the
     * individual {@code render*} methods directly instead.
     *
     * <p>Implements FR14 of add-agent-executor; FR12 of add-signal-transitions.
     *
     * @param out the buffer to append into
     * @param round the round's request; its stage's name decides the decisions the briefing carries
     *     ({@link DecisionsInScope}, FR9 of add-decision-arbiter)
     * @param controlFileContent the control file's content, or a caller-chosen
     *     placeholder string when it could not be read
     */
    public static void renderExecutorBriefing(
            StringBuilder out, StageExecutor.Request round, String controlFileContent) {
        var stage = round.stage();
        renderTaskGoal(out, round.context());
        EntrySection.render(out, round.entryExplanation());
        renderInputArtifacts(out, stage.inputs());
        renderFeedback(out, round.feedback());
        renderDecisions(out, DecisionsInScope.of(round.context(), stage.name()));
        renderControlFile(out, stage.instructionsRef(), controlFileContent);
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
            case Verdict.Fail fail -> "failed" + FindingLines.ofCheck(fail.findings());
            case Verdict.CannotVerify cannotVerify -> "cannot verify: " + cannotVerify.reason();
        };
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
        if (asked.options().all().isEmpty()) {
            out.append("  options: (none, an open question)\n");
        } else {
            out.append("  options:\n");
            for (ConsultOption option : asked.options().all()) {
                out.append("    * ").append(option.wording().forConsole()).append('\n');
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
