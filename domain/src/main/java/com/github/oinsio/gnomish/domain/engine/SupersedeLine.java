package com.github.oinsio.gnomish.domain.engine;

import java.util.regex.Pattern;

/**
 * What a human's reply opens with, read against the line that overrules an earlier decision record
 * (design D8 as amended 2026-12-07, tasks 5.4a and 5.4b, of add-decision-arbiter): {@code Supersedes: #<n>},
 * with {@code n} the record's number — its position in the task's decision list, counted from one.
 * Read only by {@link DecisionBuilder#answering}, which decides whether the number names an earlier
 * record.
 *
 * <p>The line read is the reply's first non-blank line, lines split as {@link String#lines} splits
 * them — at a line feed, a carriage return, or both (a tracker comment may end its lines with {@code
 * \r\n}); a reply with no terminator is its own first line. The whitespace around it is dropped on
 * both sides, so a blank line above it, a space before the word, or a space or carriage return the
 * tracker left after it does not hide the line: whitespace is as invisible to its author before the
 * word as after it (task 5.4b). Three readings follow:
 *
 * <ul>
 *   <li>{@link Names}: the line is {@code Supersedes: #} followed by a positive decimal number of at
 *       most nine digits written without a leading zero, and nothing else.
 *   <li>{@link Mistyped}: the line begins with the word {@code supersedes}, letter case ignored, and
 *       is not that line — {@code Supersedes: #0}, {@code #01}, {@code Supersedes:#1}, another
 *       letter case, text after the number. The reply meant a veto the factory cannot honour, so the
 *       caller's layer reports it rather than record one more decision without a word.
 *   <li>{@link Absent}: any other line, or a reply with no non-blank line. The reply is read as one
 *       without the line, as before this line existed.
 * </ul>
 *
 * <p>A near form is never honoured: a lenient parse was rejected by the design (D8, alternative
 * rejected), so the one spelling stays the one the operator guide documents.
 *
 * <p>Implements FR8, FR9 of add-decision-arbiter.
 */
sealed interface SupersedeLine {

    /** The one spelling of the line, after the whitespace around it is dropped. */
    Pattern LINE = Pattern.compile("Supersedes: #([1-9][0-9]{0,8})");

    /** The word a mistyped line begins with, compared with letter case ignored. */
    String WORD = "supersedes";

    /** The reply does not open with the word: it is read as before. */
    record Absent() implements SupersedeLine {}

    /**
     * The reply opens with the line.
     *
     * @param number the record number the line names; at least one
     * @param line the line as read, the whitespace around it dropped
     */
    record Names(int number, String line) implements SupersedeLine {}

    /**
     * The reply opens with the word but not with the line.
     *
     * @param line the line as read, the whitespace around it dropped
     */
    record Mistyped(String line) implements SupersedeLine {}

    /**
     * Reads what the reply's first non-blank line is.
     *
     * @param reply the human's reply, verbatim
     * @return the reading; never null
     */
    static SupersedeLine read(String reply) {
        String line = reply.lines()
                .filter(candidate -> !candidate.isBlank())
                .findFirst()
                .orElse("")
                .strip();
        var matcher = LINE.matcher(line);
        if (matcher.matches()) {
            return new Names(Integer.parseInt(matcher.group(1)), line);
        }
        return line.regionMatches(true, 0, WORD, 0, WORD.length()) ? new Mistyped(line) : new Absent();
    }
}
