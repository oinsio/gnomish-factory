package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.domain.engine.EntryReason;
import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.domain.engine.RuleRef;
import com.github.oinsio.gnomish.domain.engine.StageVisit;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.domain.pipeline.SignalSource;
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule;
import com.github.oinsio.gnomish.status.ReportPlane;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * The render of a {@link EscalationReport.TransitionStopped} — the transition-stopped report of
 * design D11 of add-signal-transitions — in two parts: the <b>head</b>, the arm of {@link
 * TerminalOutcomeRender#renderEscalation}, which reads the report alone (the rule, the reason, the
 * limit and the transitions since the last human act, each with its visit, its rule and its
 * source), and the <b>signals</b>, the {@code Signal:} lines a human may give at the stopped rule's
 * stage, which read the law: the signals of the stage's rules that hold {@code human} among their
 * sources. The readers of a question still asked, {@code run --resume} and {@code take}, print both
 * (D11; FR7).
 *
 * <p>A stage name and a signal name are the law's words, read back from the task branch on a
 * resume, so each leaves through the {@code plane} as a branch-document field.
 *
 * <p>Implements FR7 of add-signal-transitions.
 */
final class TransitionStoppedRender {

    private TransitionStoppedRender() {}

    /**
     * The rule, the reason with the limit, and the transitions since the last human act.
     *
     * @param stopped the escalation; never null
     * @param plane the human plane the render is bound for; never null
     * @return the head, without a trailing line break; never blank
     */
    static String head(EscalationReport.TransitionStopped stopped, ReportPlane plane) {
        return "Transition stopped: " + reason(stopped) + ".\nRule: " + rule(stopped.rule(), plane)
                + "\nTransitions since the last human act:" + transitions(stopped.transitions(), plane);
    }

    /**
     * The {@code Signal:} lines a human may give at the stopped rule's stage, under a line saying
     * where one goes; a sentence saying there is none when no rule of the stage allows {@code human}.
     *
     * @param stopped the escalation; never null
     * @param definition the task's pipeline, whose rules are read; never null
     * @param plane the human plane the render is bound for; never null
     * @return the signal lines, without a leading or trailing line break; never blank
     */
    static String signals(
            EscalationReport.TransitionStopped stopped, PipelineDefinition definition, ReportPlane plane) {
        StageDefinition stage = definition.findStage(stopped.rule().stage());
        List<TransitionRule> human = stage == null
                ? List.of()
                : stage.transitionRules().stream()
                        .filter(rule -> rule.sources().contains(SignalSource.HUMAN))
                        .toList();
        if (human.isEmpty()) {
            return "No rule of this stage takes a signal from a human; a reply is recorded as a decision.";
        }
        return "A reply may name one of these signals on its first line:"
                + human.stream()
                        .map(rule -> "\nSignal: " + name(rule.signal().name(), plane))
                        .collect(Collectors.joining());
    }

    private static String reason(EscalationReport.TransitionStopped stopped) {
        return switch (stopped.reason()) {
            case RULE_LIMIT -> "the rule limit (" + stopped.limit() + ") is reached";
            case TASK_LIMIT -> "the task limit (" + stopped.limit() + ") is reached";
            case NO_PROGRESS -> "no progress (limit " + stopped.limit() + ")";
        };
    }

    private static String transitions(List<StageVisit> transitions, ReportPlane plane) {
        if (transitions.isEmpty()) {
            return " none";
        }
        return transitions.stream().map(opened -> transition(opened, plane)).collect(Collectors.joining());
    }

    private static String transition(StageVisit opened, ReportPlane plane) {
        EntryReason reason = Objects.requireNonNull(opened.reason());
        return "\n  - visit " + opened.number() + ": " + rule(reason.rule(), plane) + ", by "
                + reason.source().wire();
    }

    private static String rule(RuleRef rule, ReportPlane plane) {
        return "stage " + name(rule.stage(), plane) + ", signal "
                + name(rule.signal().name(), plane);
    }

    private static String name(String word, ReportPlane plane) {
        return plane.field(UntrustedText.branchDocument(word));
    }
}
