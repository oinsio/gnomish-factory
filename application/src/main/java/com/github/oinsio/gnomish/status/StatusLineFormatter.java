package com.github.oinsio.gnomish.status;

import com.github.oinsio.gnomish.domain.engine.AttemptRecord;
import com.github.oinsio.gnomish.domain.engine.CheckResult;
import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.domain.engine.Finding;
import com.github.oinsio.gnomish.domain.engine.MismatchCause;
import com.github.oinsio.gnomish.domain.engine.Stop;
import com.github.oinsio.gnomish.domain.engine.Verdict;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Package-private line-formatting helpers for {@link StatusTextRenderer}: one
 * English line per domain concept (an escalation, a finding, an attempt's
 * result; a decision's head line and body are {@link DecisionLines}'). Split out from {@link
 * StatusTextRenderer} to keep both files under the project's file-size
 * guidance — the renderer assembles the
 * full-report block, this class formats the individual lines it assembles from.
 *
 * <p>Implements FR10, UX2, D7 of add-manual-run; FR6, UX2 of harden-verification-integrity; FR19,
 * UX5, FR22, UX7 of fix-egress-denial-channel.
 */
final class StatusLineFormatter {

    /** The tag an advisory note's line opens with (UX2 of harden-verification-integrity). */
    static final String ADVISORY = "advisory: ";

    private StatusLineFormatter() {}

    static String escalationLine(EscalationReport escalation, ReportPlane plane) {
        return switch (escalation) {
            case EscalationReport.AttemptsExhausted exhausted -> "attempts exhausted (limit " + exhausted.limit() + ")";
            case EscalationReport.DecisionNeeded decisionNeeded ->
                "decision needed: " + plane.render(decisionNeeded.question());
            case EscalationReport.CannotVerify cannotVerify ->
                "cannot verify " + plane.render(cannotVerify.check().label()) + ": "
                        + plane.render(cannotVerify.reason());
            case EscalationReport.PipelineMismatch pipelineMismatch ->
                switch (pipelineMismatch.cause()) {
                    case MismatchCause.StaleStage stale ->
                        "pipeline mismatch: stage \"" + plane.render(stale.stage()) + "\" not found";
                    case MismatchCause.ExecutorVersion changed ->
                        "pipeline mismatch: executor \"" + plane.render(changed.executor()) + "\" version "
                                + plane.render(changed.recorded()) + " recorded, " + plane.render(changed.current())
                                + " described";
                };
            case EscalationReport.CannotExecute cannotExecute ->
                "cannot execute: " + plane.render(cannotExecute.cause());
            case EscalationReport.BudgetExhausted budgetExhausted ->
                "budget exhausted: " + plane.render(budgetExhausted.bound());
        };
    }

    /**
     * One finding as an English line — the message, and the locator when the finding
     * carries one. Used for an attempt's egress denials, whose location is the denied
     * destination and path; details (the request kind and method) stay out of the line
     * to keep the block scannable, and are carried in full by the JSON contract.
     *
     * <p>Implements UX1 of fix-denial-report-attachment.
     */
    static String findingLine(Finding finding, ReportPlane plane) {
        String message = oneLine(finding.message(), plane);
        if (finding.location() == null) {
            return message;
        }
        return message + " (" + oneLine(finding.location(), plane) + ")";
    }

    /**
     * Neutralizes finding text for the plane the report is bound for (FR15 of add-sandbox-core): a
     * denial's host and path are chosen by the gnome, so the text is untrusted and passes the
     * findings funnel's choke point — ANSI and control sequences stripped, every line break
     * rendered as a visible escape, length capped. One finding must stay one line, or a crafted
     * path forges report rows of its own; the cap keeps a hostile locator from owning the console.
     * A report bound for the tracker additionally has its mentions broken, so a crafted path cannot
     * ping a team ({@link ReportPlane#COMMENT}). Findings as data are untouched: {@code state.json}
     * still carries them verbatim.
     *
     * <p>Was a hand-rolled {@code strip(...)}-plus-flatten pair before FR6 of
     * harden-logging-observability gave the rule one owner — this is that owner's first in-place
     * consumer.
     */
    private static String oneLine(String text, ReportPlane plane) {
        return plane.line(text);
    }

    /**
     * The lines that hang under a round's summary line, check by check in run order: a check that
     * passed carrying the platform's run URL — the label and the URL — so a green external check is
     * auditable from the report the take publishes to the tracker (NFR-O2 of add-sandbox-core;
     * finding F109 of tighten-spec-contract); and an advisory note, tagged {@code advisory} so it
     * reads distinct from a failure (FR6, UX2 of harden-verification-integrity): one line per
     * finding of an advisory fail, one {@code failed} line for one with none, and one {@code
     * unavailable} line with the reason for an advisory check that could not verify. Any other check
     * renders nothing. The URL and a finding are the check's answer, untrusted and not yet carried,
     * so they take the plane's {@link ReportPlane#line} exit; the label and the reason are carriers
     * and take {@link ReportPlane#render}. Both planes show the lines; only the neutralization
     * differs by plane. Last under each check come its own egress denials, one {@link #denialLine}
     * each behind the check's label, so a refusal reads under the check's own name and apart from
     * the round's denials (FR19, UX5 of fix-egress-denial-channel).
     */
    static List<String> checkLines(AttemptRecord record, ReportPlane plane) {
        List<String> lines = new ArrayList<>();
        for (CheckResult check : record.checkResults()) {
            String label = plane.render(check.checkRef().label());
            if (check.verdict() instanceof Verdict.Pass pass && pass.runUrl() != null) {
                lines.add(label + " passed: " + plane.line(pass.runUrl()));
            } else if (check.advisoryNote()) {
                advisoryLines(lines, label, check.verdict(), plane);
            }
            Denial.findings(check.denials()).forEach(denial -> lines.add(label + ": " + denialLine(denial, plane)));
        }
        return lines;
    }

    private static void advisoryLines(List<String> lines, String label, Verdict verdict, ReportPlane plane) {
        String head = ADVISORY + label;
        switch (verdict) {
            case Verdict.Fail fail when fail.findings().isEmpty() -> lines.add(head + " failed");
            case Verdict.Fail fail ->
                fail.findings().forEach(finding -> lines.add(head + ": " + findingLine(finding, plane)));
            case Verdict.CannotVerify cannotVerify ->
                lines.add(head + " unavailable: " + plane.render(cannotVerify.reason()));
            case Verdict.Pass ignored -> {
                // An advisory note is never a pass.
            }
        }
    }

    /**
     * Every line that hangs under a round's summary line: its {@link #checkLines}, then its egress
     * denials in the shape a finding is read in (UX1 of fix-denial-report-attachment) — the reviewer
     * needs to know nothing about guard logs to see that the gnome tried to reach somewhere it may
     * not. A quiet round has none: no empty heading, no "0 denials" noise (UX2). The one owner of a
     * round's detail, for the current stage's attempts and for a tracker report's round listing alike.
     */
    static List<String> roundDetailLines(AttemptRecord record, ReportPlane plane) {
        List<String> lines = checkLines(record, plane);
        Denial.findings(record.denials()).forEach(denial -> lines.add(denialLine(denial, plane)));
        return lines;
    }

    /**
     * The lines of the egress denials of the consult that answered a round's decision request, one
     * {@link #denialLine} each behind the tag {@code consult}, so a refusal of the arbiter reads with
     * the decision-needed round it answered and apart from the round's own denials (FR22, UX7 of
     * fix-egress-denial-channel; design D20). A round that raised no decision request, a request no
     * consult answered, and a consult refused nothing have none. Not part of {@link
     * #roundDetailLines}: the status report shows them, the tracker's round listing does not (NG4).
     */
    static List<String> consultLines(AttemptRecord record, ReportPlane plane) {
        if (!(record.stop() instanceof Stop.DecisionNeeded asked) || asked.consult() == null) {
            return List.of();
        }
        return Denial.findings(asked.consult().denials()).stream()
                .map(denial -> "consult: " + denialLine(denial, plane))
                .toList();
    }

    /**
     * One egress denial as a line, through {@link #findingLine} and therefore the findings funnel,
     * so a gnome-chosen host or path cannot rewrite the plane it is read on (NFR-S1).
     */
    static String denialLine(Finding denial, ReportPlane plane) {
        return "egress denial: " + findingLine(denial, plane);
    }

    static String resultLabel(AttemptRecord.Result result) {
        return switch (result) {
            case PASSED -> "passed";
            case QUALITY_FAILURE -> "quality failure";
            case CANNOT_VERIFY -> "cannot verify";
            case DECISION_NEEDED -> "decision needed";
            case BUDGET_EXHAUSTED -> "budget exhausted";
        };
    }

    /**
     * The round's verdict highlight: how many checks failed the stage out of those that ran, or how
     * many passed — an advisory note counted apart, as {@code n advisory}, never as a pass or a
     * failure (FR6, UX2 of harden-verification-integrity) — and the checks' total time.
     */
    static String checkHighlight(AttemptRecord record) {
        var checks = record.checkResults();
        if (checks.isEmpty()) {
            return "no checks";
        }
        long failed = checks.stream().filter(CheckResult::failsStage).count();
        long advisory = checks.stream().filter(CheckResult::advisoryNote).count();
        String verdictSummary = failed == 0
                ? (checks.size() - advisory) + " checks passed"
                : failed + "/" + checks.size() + " checks failed";
        String notes = advisory == 0 ? "" : ", " + advisory + " advisory";
        return verdictSummary + notes + ", " + totalMillis(record) + "ms";
    }

    private static long totalMillis(AttemptRecord record) {
        return record.checkResults().stream()
                .map(CheckResult::duration)
                .mapToLong(Duration::toMillis)
                .sum();
    }
}
