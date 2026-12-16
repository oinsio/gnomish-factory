package com.github.oinsio.gnomish.status;

import com.github.oinsio.gnomish.domain.engine.TokenUsage;
import com.github.oinsio.gnomish.domain.engine.UsageCost;
import com.github.oinsio.gnomish.domain.engine.UsageFold;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.time.Duration;
import java.util.StringJoiner;

/**
 * The cells of {@link UsageMarkdownRenderer}'s tables: how one value is spelled in a Markdown
 * report bound for a pull request or a tracker comment. Formatting only — every number it is handed
 * is already a sum of the one {@link UsageFold}, and the token counts are counted together by the
 * fold too (design D16 of define-executor-contract).
 *
 * <p>The figures are the compact ones a human reads (UX4, design D8 of
 * fix-untruthful-operator-reports): a figure of 1000 and above is rounded to one decimal with a
 * unit ({@code 141.2M}), a duration is spelled in hours, minutes and seconds. The exact figures stay
 * in {@code gnomish usage --json}. The duration cell is the one text of a duration on the operator's
 * planes: the summary line's {@code wall=} ({@link AnchorLog}) reads it too, so the log and the
 * comment show one form.
 *
 * <p>The words of a cost cell are not spelled here: {@link UsageCostWords} owns them — a lower
 * bound included — for every plane that shows one (FR20, UX4, design D15); this class hands it the
 * compact form of the unpriced token count. A name the task branch's
 * own records carry — a stage, a model id — crossed the trust boundary, so it leaves through the
 * comment plane's inline exit and has its table separator escaped, keeping a hostile name inside its
 * own cell (NFR-S1).
 *
 * <p>Implements FR20 of define-executor-contract; FR10, UX1, UX4, NFR-S1 of
 * fix-untruthful-operator-reports.
 */
final class UsageMarkdownCells {

    /** The units of a compact figure, each a thousand times the one before it. */
    private static final String[] UNITS = {"k", "M", "G", "T"};

    private UsageMarkdownCells() {}

    /**
     * A name read from the task branch as one table cell.
     *
     * @param name the raw name; never null
     * @return the neutralized cell text, its pipes escaped and its line breaks folded to spaces
     */
    static String name(String name) {
        return UntrustedText.branchDocument(name)
                .forCommentInline()
                .replace("|", "\\|")
                .replace('\n', ' ');
    }

    /**
     * A figure as a human reads it: below 1000 as it is, otherwise rounded half up to one decimal of
     * the largest unit that keeps it under a thousand ({@code 1.0k}, {@code 141.2M}).
     *
     * @param figure the figure; never negative
     * @return the compact figure
     */
    static String figure(long figure) {
        if (figure < 1000) {
            return Long.toString(figure);
        }
        long divisor = 1000;
        for (int unit = 0; ; unit++) {
            // Tenths of the unit, rounded half up, without adding to the figure (no overflow).
            long tenth = divisor / 10;
            long tenths = figure / tenth + (figure % tenth >= tenth / 2 ? 1 : 0);
            if (tenths < 10_000 || unit == UNITS.length - 1) {
                return tenths / 10 + "." + tenths % 10 + UNITS[unit];
            }
            divisor *= 1000;
        }
    }

    /** A cost in {@link UsageCostWords}' words, its unpriced token count compact. */
    static String cost(UsageCost cost) {
        return UsageCostWords.cost(cost, UsageMarkdownCells::figure);
    }

    /** One figure's four kinds counted together, as one compact cell. */
    static String count(TokenUsage tokens) {
        return figure(UsageFold.count(tokens));
    }

    /** The four kinds of one figure and their count, as five compact cells of a row. */
    static String kinds(TokenUsage tokens) {
        return figure(tokens.input()) + " | " + figure(tokens.output()) + " | " + figure(tokens.cacheCreation()) + " | "
                + figure(tokens.cacheRead()) + " | " + count(tokens);
    }

    /**
     * A duration in hours, minutes and seconds, a unit of zero left out ({@code 1 h 2 min 5 s},
     * {@code 1 h 2 min}, {@code 59 s}); a duration under a second is {@code 0 s}.
     *
     * @param duration the time; never null, never negative
     * @return the rendered time
     */
    static String duration(Duration duration) {
        long seconds = duration.toSeconds();
        if (seconds == 0) {
            return "0 s";
        }
        StringJoiner joiner = new StringJoiner(" ");
        if (seconds >= 3600) {
            joiner.add(seconds / 3600 + " h");
        }
        if (seconds % 3600 >= 60) {
            joiner.add(seconds % 3600 / 60 + " min");
        }
        if (seconds % 60 > 0) {
            joiner.add(seconds % 60 + " s");
        }
        return joiner.toString();
    }
}
