package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.domain.engine.EntryReason;
import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.domain.engine.RuleRef;
import com.github.oinsio.gnomish.domain.engine.SignalLine;
import com.github.oinsio.gnomish.domain.engine.StageVisit;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.domain.pipeline.SignalSource;
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule;
import com.github.oinsio.gnomish.status.RepeatedFindingLines;
import com.github.oinsio.gnomish.status.ReportPlane;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;
import java.util.stream.Collectors;

/**
 * The render of a {@link EscalationReport.TransitionStopped} — the transition-stopped report of
 * design D11 of add-signal-transitions — in two parts: the <b>head</b>, the arm of {@link
 * TerminalOutcomeRender#renderEscalation}, which reads the report alone (the rule, the reason, the
 * limit, for no progress the findings that repeat, and the transitions since the last human act, each
 * with its visit, its rule and its source), and the <b>signals</b>, the {@code Signal:} lines a human may give at the stopped rule's
 * stage, which read the law: the signals of the stage's rules that hold {@code human} among their
 * sources. The readers of a question still asked, {@code run --resume} and {@code take}, print both
 * (D11; FR7).
 *
 * <p>A stage name and a signal name are the law's words, read back from the task branch on a
 * resume, so each leaves through the {@code plane} as a branch-document field. A finding is an
 * agent's or a program's text and leaves through {@link RepeatedFindingLines}.
 *
 * <p>Implements FR7, FR14, UX2 of add-signal-transitions.
 */
final class TransitionStoppedRender {

    private TransitionStoppedRender() {}

    /**
     * The reason with the limit, the rule, the findings that repeat when there are any, and the
     * transitions since the last human act.
     *
     * @param stopped the escalation; never null
     * @param plane the human plane the render is bound for; never null
     * @return the head, without a trailing line break; never blank
     */
    static String head(EscalationReport.TransitionStopped stopped, ReportPlane plane) {
        return "Transition stopped: " + reason(stopped) + ".\nRule: " + rule(stopped.rule(), plane)
                + repeated(stopped, plane) + "\nTransitions since the last human act:"
                + transitions(stopped.transitions(), plane);
    }

    /**
     * The {@link #signalLines} of the stopped rule's stage, or a sentence saying there is none when no
     * rule of the stage allows {@code human}: this stop requires a reply, and its reader looks for one.
     *
     * @param stopped the escalation; never null
     * @param definition the task's pipeline, whose rules are read; never null
     * @return the signal lines, without a leading or trailing line break; never blank
     */
    static String signals(EscalationReport.TransitionStopped stopped, PipelineDefinition definition) {
        String lines = signalLines(definition, stopped.rule().stage());
        return lines.isEmpty()
                ? "No rule of this stage takes a signal from a human; a reply is recorded as a decision."
                : lines;
    }

    /**
     * The {@code Signal:} lines a human may give at {@code stage}, under a line saying where one goes:
     * the one rendering of them, for a stopped transition, a question the gnome asked, a checkpoint and a
     * pipeline mismatch at a gate. The line is
     * {@link SignalLine}'s own, so a reply that repeats it is read back as that signal. It is
     * one text on every plane: a signal's name holds no character a plane rewrites.
     *
     * <p>Implements FR7, FR9, UX3 of add-signal-transitions.
     *
     * @param definition the task's pipeline, whose rules are read; never null
     * @param stage the name of the stage whose rules are read; never null
     * @return the signal lines, without a leading or trailing line break; empty when no rule of the
     *     stage allows {@code human}, and empty when the law no longer has the stage
     */
    static String signalLines(PipelineDefinition definition, String stage) {
        StageDefinition found = definition.findStage(stage);
        List<TransitionRule> human = found == null
                ? List.of()
                : found.transitionRules().stream()
                        .filter(rule -> rule.sources().contains(SignalSource.HUMAN))
                        .toList();
        if (human.isEmpty()) {
            return "";
        }
        return "A reply may name one of these signals on its first line:"
                + human.stream()
                        .map(rule -> "\n" + SignalLine.spell(rule.signal()))
                        .collect(Collectors.joining());
    }

    private static String reason(EscalationReport.TransitionStopped stopped) {
        return switch (stopped.reason()) {
            case RULE_LIMIT -> "the rule limit (" + stopped.limit() + ") is reached";
            case TASK_LIMIT -> "the task limit (" + stopped.limit() + ") is reached";
            case NO_PROGRESS ->
                "no progress, the rule fired " + stopped.limit() + " times in a row with the same blocking finding";
        };
    }

    private static String repeated(EscalationReport.TransitionStopped stopped, ReportPlane plane) {
        String lines = RepeatedFindingLines.of(stopped, "  - ", plane);
        return lines.isEmpty() ? "" : "\nRepeated findings:\n" + lines.stripTrailing();
    }

    private static String transitions(List<StageVisit> transitions, ReportPlane plane) {
        if (transitions.isEmpty()) {
            return " none";
        }
        return transitions.stream().map(opened -> transition(opened, plane)).collect(Collectors.joining());
    }

    private static String transition(StageVisit opened, ReportPlane plane) {
        EntryReason reason = opened.openedBySignal().orElseThrow();
        return "\n  - visit " + opened.number() + ": " + rule(reason.rule(), plane) + ", by "
                + reason.source().wire();
    }

    /** One rule by its two names, {@code stage <stage>, signal <signal>}, each as a branch-document field. */
    static String rule(RuleRef rule, ReportPlane plane) {
        return "stage " + name(rule.stage(), plane) + ", signal "
                + name(rule.signal().name(), plane);
    }

    private static String name(String word, ReportPlane plane) {
        return plane.field(UntrustedText.branchDocument(word));
    }
}
