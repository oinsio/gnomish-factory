package com.github.oinsio.gnomish.status;

import com.github.oinsio.gnomish.domain.engine.Decision;
import com.github.oinsio.gnomish.domain.engine.DecisionsInScope;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * A task's decisions as the text render of {@code gnomish status} lists them (design D8 as amended
 * 2026-12-07, task 5.4a, of add-decision-arbiter): each line opens with the record's number — its
 * position in the task's decision list, counted from one, the number a {@code Supersedes: #<n>} line
 * names — so the human who wants to overrule a record reads its number where they meet it. A
 * superseded record says which record overrules it. Which records are superseded is not decided
 * here: it is read from the one owner of the superseded set, {@link DecisionsInScope#supersededBy},
 * the function the prompts' choice of decisions excludes by. When more than one later record names a
 * record, that function keeps the earliest, so the mark never changes once printed (task 5.4b).
 *
 * <p>A decision's text leaves through the render's {@link ReportPlane} (design D8 as amended
 * 2026-12-07, tasks 5.4b and 5.4c), as every other untrusted field of the report does. The text is
 * read back from the task-branch document — a human's reply the tracker held, or an arbiter's chosen
 * option and rationale, model text shaped by the working copy — so it is minted as {@link
 * UntrustedText#branchDocument} here, where it leaves, as the advisory note's text is. A decision is
 * therefore two parts: a <b>head line</b> the factory writes — the number, the superseded mark, the
 * author and the stage, the last two through {@link ReportPlane#field}, which keeps each on that
 * line — and under it the <b>body</b>, through {@link ReportPlane#block}: shown as it is, hostile
 * characters made visible, on the operator's terminal, and the labeled fence on the tracker plane.
 * A reply is prose of any number of lines, and no line of it can read as a line of the report, a
 * decision's head line included — the shape the advisory note already has.
 *
 * <p>The body is indented under its head as one unit, every line alike, so its lines keep their
 * structure among themselves. A listed decision is a list item, {@code "  - "}, whose content
 * column is four: the body is indented four so that its block belongs to the item. The last
 * decision's head follows a label of the report's own, not a list marker, so its body is indented
 * two — under four, as a fence must be to stay a fence and not turn into the head's paragraph. The
 * question and the options a decision answers are not rendered here, so they have no exit.
 *
 * <p>The JSON render is not this class's: its decisions array is in list order, so an entry's
 * position is its number.
 *
 * <p>The {@code Decisions:} block is spelled here once, by {@link #block}: the full text render
 * prints it (and through it the finish and checkpoint reports of {@link TrackerReport}), and the
 * escalation park and re-park comment print the same block after the question (design D9 as
 * amended 2026-12-07, task 6.3, of add-decision-arbiter), so a tracker reader meets one list shape.
 *
 * <p>Implements FR8, FR9 of add-decision-arbiter; FR10, UX2 of add-manual-run.
 */
public final class DecisionLines {

    private DecisionLines() {}

    private static final String ITEM = "  - ";
    private static final String ITEM_BODY = "    ";
    private static final String LAST_BODY = "  ";

    /**
     * The task's {@code Decisions:} block: the heading line, then one item per decision of {@link
     * #listed}, each line ended by a line break. A task with no decision has no block — nothing at
     * all, no heading and no "none" line.
     *
     * @param decisions the task's full decision list, in order — the list the numbers count in
     * @param plane the human plane the render is bound for; never null
     * @return the block ending in a line break, or the empty string for an empty list; never null
     */
    public static String block(List<Decision> decisions, ReportPlane plane) {
        if (decisions.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder("Decisions:\n");
        for (String item : listed(decisions, plane)) {
            out.append(item).append('\n');
        }
        return out.toString();
    }

    /**
     * Every decision of the task, one list item each, in list order: the head line behind the
     * item's marker, the body under it.
     *
     * @param decisions the task's full decision list, in order — the list the numbers count in
     * @param plane the human plane the render is bound for; never null
     * @return one item per decision, each without a trailing line break; never null, empty for an
     *     empty list
     */
    static List<String> listed(List<Decision> decisions, ReportPlane plane) {
        Map<Integer, Integer> superseded = DecisionsInScope.supersededBy(decisions);
        List<String> items = new ArrayList<>();
        for (int index = 0; index < decisions.size(); index++) {
            items.add(item(decisions, superseded, index, plane, Integer.MAX_VALUE));
        }
        return items;
    }

    /**
     * One list item: the head line of the decision at {@code index} behind the item's marker, and
     * its body under it, the text cut head and tail to {@code textCap} characters before it is
     * rendered (the decision list's short form, design D16 of add-decision-arbiter).
     *
     * @param decisions the task's full decision list, in order — the list the numbers count in
     * @param index the decision's index in {@code decisions}
     * @param plane the human plane the render is bound for; never null
     * @param textCap the characters the decision's text may keep; at least {@link
     *     UntrustedText#MIN_CAP_CHARS}
     * @return the item, without a trailing line break; never null
     */
    static String item(List<Decision> decisions, int index, ReportPlane plane, int textCap) {
        return item(decisions, DecisionsInScope.supersededBy(decisions), index, plane, textCap);
    }

    private static String item(
            List<Decision> decisions, Map<Integer, Integer> superseded, int index, ReportPlane plane, int textCap) {
        int number = index + 1;
        Decision decision = decisions.get(index);
        UntrustedText text = UntrustedText.branchDocument(decision.body()).cappedTo(textCap);
        return ITEM + head(number, decision, superseded.get(number), plane) + body(text, plane, ITEM_BODY);
    }

    /**
     * The task's last decision: its head line, which no later record exists to mark superseded, and
     * the body under it.
     *
     * @param number its number, the length of the task's decision list
     * @param decision the last decision
     * @param plane the human plane the render is bound for; never null
     * @return the head line and the body, without a trailing line break; never null
     */
    static String last(int number, Decision decision, ReportPlane plane) {
        return head(number, decision, null, plane)
                + body(UntrustedText.branchDocument(decision.body()), plane, LAST_BODY);
    }

    private static String head(int number, Decision decision, @Nullable Integer supersededBy, ReportPlane plane) {
        StringBuilder head = new StringBuilder("#").append(number);
        if (supersededBy != null) {
            head.append(" (superseded by #").append(supersededBy).append(')');
        }
        if (decision.author() != null) {
            head.append(" (by ")
                    .append(plane.field(UntrustedText.branchDocument(decision.author())))
                    .append(')');
        }
        if (decision.stage() != null) {
            head.append(" [stage: ")
                    .append(plane.field(UntrustedText.branchDocument(decision.stage())))
                    .append(']');
        }
        return head.toString();
    }

    private static String body(UntrustedText text, ReportPlane plane, String indent) {
        String block = plane.block(text);
        return "\n" + indent + block.replace("\n", "\n" + indent);
    }
}
