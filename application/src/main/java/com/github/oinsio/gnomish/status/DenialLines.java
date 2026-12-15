package com.github.oinsio.gnomish.status;

import com.github.oinsio.gnomish.domain.engine.AttemptRecord;
import com.github.oinsio.gnomish.domain.engine.CheckResult;
import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.domain.engine.Finding;
import com.github.oinsio.gnomish.domain.engine.Stop;
import java.util.List;

/**
 * The egress denials of a status report as English lines, one shape for every place a denial is read
 * — {@link #line}, behind a tag that names whose refusal it was: a check's label, {@code consult}, or
 * none for the round's own and an escalation's. Every line passes the findings funnel through {@link
 * StatusLineFormatter#findingLine}, so a gnome-chosen host or path cannot rewrite the plane it is read
 * on (NFR-S1). A source that holds no denial renders nothing: no heading, no "0 denials" noise (UX2 of
 * fix-denial-report-attachment).
 *
 * <p>Implements UX1, UX2 of fix-denial-report-attachment; FR2, UX1, UX2 of
 * fix-denial-attribution-durability; FR19, UX5, UX6, FR22, UX7 of fix-egress-denial-channel.
 */
final class DenialLines {

    private DenialLines() {}

    /** One egress denial as a line, through the findings funnel. */
    static String line(Finding denial, ReportPlane plane) {
        return "egress denial: " + StatusLineFormatter.findingLine(denial, plane);
    }

    /**
     * A check's own egress denials, one {@link #line} each behind the check's label, so a refusal reads
     * under the check's own name and apart from the round's denials (FR19, UX5 of
     * fix-egress-denial-channel).
     */
    static List<String> ofCheck(String label, CheckResult check, ReportPlane plane) {
        return Denial.findings(check.denials()).stream()
                .map(denial -> label + ": " + line(denial, plane))
                .toList();
    }

    /** The round's own egress denials, one {@link #line} each, untagged (UX1 of fix-denial-report-attachment). */
    static List<String> ofRound(AttemptRecord record, ReportPlane plane) {
        return Denial.findings(record.denials()).stream()
                .map(denial -> line(denial, plane))
                .toList();
    }

    /**
     * The lines of the egress denials of the consult that answered a round's decision request, one
     * {@link #line} each behind the tag {@code consult}, so a refusal of the arbiter reads with the
     * decision-needed round it answered and apart from the round's own denials (FR22, UX7 of
     * fix-egress-denial-channel; design D20). A round that raised no decision request, a request no
     * consult answered, and a consult refused nothing have none. Not part of {@link
     * StatusLineFormatter#roundDetailLines}: the status report shows them, the tracker's round listing
     * does not (NG4).
     */
    static List<String> ofConsult(AttemptRecord record, ReportPlane plane) {
        if (!(record.stop() instanceof Stop.DecisionNeeded asked) || asked.consult() == null) {
            return List.of();
        }
        return Denial.findings(asked.consult().denials()).stream()
                .map(denial -> "consult: " + line(denial, plane))
                .toList();
    }

    /**
     * The task's interrupted-round denials — what a round that was not finished was refused, read from
     * the task's record (FR19, UX6 of fix-egress-denial-channel; design D16) — under their own heading,
     * so they read apart from every finished round's denials. A task that holds none renders nothing.
     */
    static String interruptedRound(List<Denial> denials, ReportPlane plane) {
        return denials.isEmpty() ? "" : "Interrupted round (not finished):\n" + indented(denials, plane);
    }

    /**
     * Denials flush under a heading line, each {@link #line} indented by two spaces and ended by a line
     * break — the interrupted round's, and a {@code CannotExecute} escalation's, whose round left no
     * attempt line to hang them under (FR2, UX1, UX2 of fix-denial-attribution-durability).
     */
    static String indented(List<Denial> denials, ReportPlane plane) {
        StringBuilder out = new StringBuilder();
        for (Finding denial : Denial.findings(denials)) {
            out.append("  ").append(line(denial, plane)).append('\n');
        }
        return out.toString();
    }
}
