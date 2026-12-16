package com.github.oinsio.gnomish.status;

import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * A task's usage as Markdown, by its named parts (design D8 of fix-untruthful-operator-reports):
 * the report {@code gnomish usage --markdown} prints, and the parts a tracker report composes into a
 * comment that a budget may shorten — the collapsed tables are dropped first, the stage table next,
 * and the totals lines are kept (FR12).
 *
 * <p>A part a report of no rounds does not have is the empty string, never a heading over an empty
 * table. Every part is complete Markdown on its own: none relies on the one before it for a blank
 * line, so a part can be left out without breaking the next one.
 *
 * <p>Implements FR10, FR12, UX3 of fix-untruthful-operator-reports; FR20 of
 * define-executor-contract.
 *
 * @param heading the report's heading, {@link UsageMarkdownRenderer#HEADING}
 * @param totals the two lines a human reads without the tables — the three times, then the rounds,
 *     the tokens and the cost (UX3) — or the sentence that no round is recorded
 * @param stages the per-stage table under its own heading, its total row last; empty without rounds
 * @param breakdown the per-role and per-model tables inside one collapsed block; empty without
 *     rounds
 * @param source the line naming what the figures were read from; empty without rounds
 */
public record UsageMarkdown(String heading, String totals, String stages, String breakdown, String source) {

    /**
     * The whole report: every part that is not empty, in order, a blank line between two.
     *
     * @return the report, ready to post verbatim
     */
    public String joined() {
        return Stream.of(heading, totals, stages, breakdown, source)
                .filter(part -> !part.isEmpty())
                .collect(Collectors.joining("\n\n"));
    }
}
