package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.tracker.ParkReason;
import com.github.oinsio.gnomish.app.take.TakeOutcomeMapper;
import com.github.oinsio.gnomish.domain.engine.Decision;
import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.status.DecisionLines;
import com.github.oinsio.gnomish.status.ReportPlane;
import com.github.oinsio.gnomish.status.TrackerCommentFit;
import com.github.oinsio.gnomish.status.TrackerCommentFit.Part;
import com.github.oinsio.gnomish.status.TrackerCommentFit.Shortening;
import java.util.ArrayList;
import java.util.List;

/**
 * The tracker comment of an escalation park — the one function both writers of it call: the fresh
 * park of {@link TakeEscalationExit} (and the deferred park a resume reconciles through it) and the
 * re-park of {@link TakeDecisionResume}, which restates the question a returned task still has no
 * answer to (design D9 as amended 2026-12-07, task 6.3, of add-decision-arbiter).
 *
 * <p>The comment is three sections in a fixed order, separated by a blank line: the question (the
 * one escalation render, {@link TerminalOutcomeRender#renderEscalation} on the {@link
 * ReportPlane#COMMENT} plane), the task's decisions (the {@code Decisions:} block {@link
 * DecisionLines#block} spells for every tracker report, so a human asked to act reads every
 * decision with its number and author, the number a {@code Supersedes: #<n>} line names), and the
 * return path for the park's reason, then the delivery note of a park whose fence found origin
 * behind, a part of its own that never shortens (D16 as amended 2026-12-07). A task with no decision has no decisions section. The three
 * are named parts of one {@link TrackerCommentFit} (design D16 of add-decision-arbiter): over the
 * comment budget the decision list keeps its newest records under one line naming how many are not
 * listed and {@code gnomish status}, then its newest text is cut; the question, its options and the
 * return path lose nothing here — only the tracker port's backstop may cut them. A question the gnome
 * asked is two parts of the escalation render ({@link DecisionNeededRender}): its head — the question,
 * the options and the arbiter's verdict or its absence, the arbiter's analysis beside the question —
 * never shortens; the consult history of a spent cap repeats records the decision list carries, so
 * it collapses to one line naming their count before any record leaves the list (UX2, NFR-O1).
 *
 * <p>A condition park — an abort, an unreadable law, a failed base, a quarantine — asks nothing of
 * the task and does not come here: it carries no decisions.
 *
 * <p>Implements FR8, D9, NFR-R3, D16, NFR-O1, UX2 of add-decision-arbiter; FR13, D12, UX3 of add-tracker-port.
 */
final class EscalationParkComment {

    private static final String ESCALATION_RETURN_PATH =
            "Reply in the tracker and move the task back to ready to continue.";
    private static final String INFRA_RETURN_PATH =
            "Fix the environment or pipeline issue, then move the task back to ready to retry.";
    private static final String SECTION_BREAK = "\n\n";

    private EscalationParkComment() {}

    /**
     * The park comment of {@code escalation} for a task whose decision list is {@code decisions}.
     *
     * @param escalation the escalation the task parks on; never null
     * @param decisions the task's full decision list, in order — the list the numbers count in; never
     *     null
     * @param note the park's delivery note, a part after the return path, or an empty string for a
     *     write no delivery fence precedes; never null
     * @return the comment text; never null
     */
    static String compose(EscalationReport escalation, List<Decision> decisions, String note) {
        List<Part> parts = new ArrayList<>(question(escalation));
        parts.add(Part.fixed(SECTION_BREAK));
        parts.add(TrackerCommentFit.decisionList(decisions, ReportPlane.COMMENT, "\n"));
        parts.add(Part.fixed(returnPath(TakeOutcomeMapper.parkReason(escalation))));
        return TrackerCommentFit.fitted(parts, note);
    }

    /**
     * The escalation's own parts: a question the gnome asked is its head — never shortened — and its
     * consult history, which collapses at {@link Shortening#CONSULT_HISTORY}; together they are the
     * one escalation render. Every other escalation is that render whole, never shortened.
     */
    private static List<Part> question(EscalationReport escalation) {
        if (escalation instanceof EscalationReport.DecisionNeeded asked) {
            return List.of(
                    Part.fixed(DecisionNeededRender.head(asked, ReportPlane.COMMENT)),
                    Part.collapsing(
                            Shortening.CONSULT_HISTORY,
                            DecisionNeededRender.history(asked, ReportPlane.COMMENT),
                            DecisionNeededRender.historyShort(asked)));
        }
        return List.of(Part.fixed(TerminalOutcomeRender.renderEscalation(escalation, ReportPlane.COMMENT)));
    }

    private static String returnPath(ParkReason reason) {
        return reason == ParkReason.ESCALATION ? ESCALATION_RETURN_PATH : INFRA_RETURN_PATH;
    }
}
