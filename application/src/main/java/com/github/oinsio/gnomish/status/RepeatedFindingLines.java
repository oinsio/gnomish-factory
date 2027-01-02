package com.github.oinsio.gnomish.status;

import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import java.util.stream.Collectors;

/**
 * The findings that repeat in a transition stopped for no progress ({@link
 * EscalationReport.TransitionStopped#findings}) as English lines, one per finding: the message, and the
 * place when it has one. The transition-stopped report and the status text print them through here.
 *
 * <p>A finding is an agent's or a program's text, so each line passes the findings funnel ({@link
 * StatusLineFormatter#findingLine}): it cannot open a line of its own and forge one of the report's.
 *
 * <p>Implements FR14 of add-signal-transitions.
 */
public final class RepeatedFindingLines {

    private RepeatedFindingLines() {}

    /**
     * One line per finding, in the order the refused firing gave them.
     *
     * @param stopped the escalation; never null
     * @param marker what opens each line, its indentation included; never null
     * @param plane the human plane the render is bound for; never null
     * @return the lines, each ended by a line break; empty for a stop on a spent limit
     */
    public static String of(EscalationReport.TransitionStopped stopped, String marker, ReportPlane plane) {
        return stopped.findings().stream()
                .map(result -> marker + StatusLineFormatter.findingLine(result.finding(), plane) + "\n")
                .collect(Collectors.joining());
    }
}
