package com.github.oinsio.gnomish.status;

import com.github.oinsio.gnomish.domain.engine.EntryReason;
import com.github.oinsio.gnomish.domain.engine.Position;
import com.github.oinsio.gnomish.domain.engine.RuleRef;
import com.github.oinsio.gnomish.domain.engine.StageVisit;

/**
 * The text lines of a task's visit and transitions in a status report (design D21 of
 * add-signal-transitions): the visit line, one line naming the law the lines below it were read
 * against, the block of counts against their limits, and the pending signal of a gate.
 *
 * <p>A stage name and a signal name are read back from the task branch, so each leaves through the
 * plane's one-line rendering, as the reason does.
 *
 * <p>Implements FR16, UX4 of add-signal-transitions.
 */
final class StandingLines {

    private StandingLines() {}

    /**
     * The visit's number and opening and, when a signal sent the task to the stage, the rule followed
     * and who gave the signal. Only a signalled visit is said to be opened by the rule: a visit a
     * return or a decision opened keeps the reason, and the line says how the stage was entered.
     */
    static String visit(StageVisit visit, ReportPlane plane) {
        EntryReason reason = visit.reason();
        String by = reason == null
                ? ""
                : (visit.openedBySignal().isPresent() ? " by " : "; stage entered by ") + rule(reason.rule(), plane)
                        + ", signal from the " + reason.source().wire();
        return "Visit: " + visit.number() + " (opened " + visit.opening().wire() + by + ")\n";
    }

    /** The lines of the standing; empty when the task took no transition and holds no pending signal. */
    static String of(StatusStanding standing, ReportPlane plane) {
        return LawSection.of(standing).map(law -> law(law, plane)).orElse("")
                + (standing.anyTransition() ? transitions(standing, plane) : "")
                + standing.gate().map(gate -> gate(gate, plane)).orElse("");
    }

    private static String transitions(StatusStanding standing, ReportPlane plane) {
        StringBuilder out = new StringBuilder("Transitions since the last human act:\n");
        for (StatusStanding.RuleCount counted : standing.rules()) {
            out.append("  ")
                    .append(rule(counted.rule(), plane))
                    .append(": ")
                    .append(counted.count())
                    .append(limit(counted.limit()))
                    .append('\n');
        }
        return out.append("  task: ")
                .append(standing.taskCount())
                .append(limit(standing.taskLimit()))
                .append("\n  lifetime: ")
                .append(standing.lifetime())
                .append('\n')
                .toString();
    }

    /** The law line; empty for a running command's report, which was read against its own run's law. */
    private static String law(StatusLawReading law, ReportPlane plane) {
        return switch (law) {
            case StatusLawReading.OfRun(var definition) -> "";
            case StatusLawReading.AtCommit(var definition, var commit) -> "Law at " + commit.hex() + "\n";
            case StatusLawReading.NotRead(var reason) -> "Law not read: " + plane.field(reason) + "\n";
        };
    }

    private static String limit(StatusStanding.Limit limit) {
        return switch (limit) {
            case StatusStanding.Limit.Known(int value) -> " of " + value;
            case StatusStanding.Limit.Unknown() -> " (limit unknown)";
            case StatusStanding.Limit.RuleGone() -> " (rule gone from the law)";
        };
    }

    private static String gate(StatusStanding.Gate gate, ReportPlane plane) {
        return "Pending signal: " + plane.line(gate.signal().signal().name()) + " (from the "
                + gate.signal().source().wire() + "); " + approval(gate.approval(), plane) + "\n";
    }

    private static String approval(StatusStanding.Approval approval, ReportPlane plane) {
        return switch (approval) {
            case StatusStanding.Approval.Leads(Position position) ->
                switch (position) {
                    case Position.AtStage(String stage) -> "an approval leads to " + plane.line(stage);
                    case Position.AwaitingApproval(String stage) ->
                        "an approval leads to the gate of " + plane.line(stage);
                    case Position.PipelineEnd() -> "an approval leads to the end of the pipeline";
                };
            case StatusStanding.Approval.Unknown() -> "the stage an approval leads to is unknown";
            case StatusStanding.Approval.RuleGone() ->
                "its rule is gone from the law, so an approval leads to no stage";
        };
    }

    private static String rule(RuleRef rule, ReportPlane plane) {
        return plane.line(rule.stage()) + "/" + plane.line(rule.signal().name());
    }
}
