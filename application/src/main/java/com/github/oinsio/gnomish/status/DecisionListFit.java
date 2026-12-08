package com.github.oinsio.gnomish.status;

import com.github.oinsio.gnomish.domain.engine.Decision;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;

/**
 * The decision list's short form (design D16 of add-decision-arbiter): the {@code Decisions:} block
 * of {@link DecisionLines} shortened to a budget. The oldest records leave first, one at a time,
 * and one line under the heading names how many are not listed and that {@code gnomish status} lists
 * every decision; the records kept keep their numbers, so a {@code Supersedes: #<n>} line still
 * names the record it means. Only when the newest record alone is too long is its text cut head and
 * tail; when even the cut text does not fit, no record is listed and the line counts them all.
 *
 * <p>Implements FR8, NFR-R3, D16 of add-decision-arbiter.
 */
final class DecisionListFit {

    private static final String HEADING = "Decisions:\n";

    private DecisionListFit() {}

    /**
     * The block within {@code budget} characters when any shortening reaches it: in full, else with
     * the fewest oldest records left out, else the newest alone with its text cut, else none.
     *
     * @param decisions the task's full decision list, in order; never null
     * @param plane the plane the block is bound for; never null
     * @param budget the characters the block may fill
     * @return the block, every line ending in a line break; the empty string for an empty list
     */
    static String within(List<Decision> decisions, ReportPlane plane, int budget) {
        String full = DecisionLines.block(decisions, plane);
        if (full.length() <= budget || decisions.isEmpty()) {
            return full;
        }
        List<String> items = DecisionLines.listed(decisions, plane);
        for (int omitted = 1; omitted < items.size(); omitted++) {
            String block = render(omitted, items.subList(omitted, items.size()));
            if (block.length() <= budget) {
                return block;
            }
        }
        return cut(decisions, plane, budget);
    }

    /**
     * The newest record with its text cut until the block fits, each try taking off what the last
     * one was over by; no record at all when the text would fall under the carrier's least cut.
     */
    private static String cut(List<Decision> decisions, ReportPlane plane, int budget) {
        int newest = decisions.size() - 1;
        int cap = UntrustedText.branchDocument(decisions.get(newest).body()).length();
        while (cap >= UntrustedText.MIN_CAP_CHARS) {
            String block = render(newest, List.of(DecisionLines.item(decisions, newest, plane, cap)));
            if (block.length() <= budget) {
                return block;
            }
            // At least one character each try, so the walk down to the least cut always ends.
            cap -= Math.max(1, block.length() - budget);
        }
        return render(decisions.size(), List.of());
    }

    /** The heading, the line naming the {@code omitted} oldest records when there are any, the kept items. */
    private static String render(int omitted, List<String> kept) {
        StringBuilder out = new StringBuilder(HEADING);
        if (omitted > 0) {
            out.append("  ").append(notice(omitted)).append('\n');
        }
        kept.forEach(item -> out.append(item).append('\n'));
        return out.toString();
    }

    /** The one line that says how many records the block leaves out and where every one is listed. */
    static String notice(int omitted) {
        return "(" + omitted + " decisions not listed here; `gnomish status` lists every decision)";
    }
}
