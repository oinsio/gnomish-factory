package com.github.oinsio.gnomish.domain.engine;

/**
 * The line a human's reply opens with: the one a directive of the reply is read from. A reply carries
 * at most one directive, because this is the only line {@link SupersedeLine} and {@link SignalLine}
 * read (NG3 of add-signal-transitions).
 *
 * <p>Lines are split as {@link String#lines} splits them: at a line feed, a carriage return, or both,
 * since a tracker comment may end its lines with {@code \r\n}. A reply with no terminator is its own
 * first line. A blank line above the directive, a space before it, or a space or a carriage return the
 * tracker left after it does not hide it, because whitespace is invisible to its author (design D8 as
 * amended, task 5.4b, of add-decision-arbiter).
 *
 * <p>Implements FR8 of add-decision-arbiter; FR10 of add-signal-transitions.
 */
final class ReplyOpening {

    /** Never instantiated: a static-only utility. */
    private ReplyOpening() {
        throw new AssertionError("no instances");
    }

    /**
     * The first non-blank line of {@code reply}, the whitespace around it dropped; empty when the
     * reply has none.
     *
     * @param reply the human's reply, verbatim
     */
    static String lineOf(String reply) {
        return reply.lines()
                .filter(candidate -> !candidate.isBlank())
                .findFirst()
                .orElse("")
                .strip();
    }

    /**
     * Whether {@code line} begins with {@code word}, letter case ignored: the test by which a mistyped
     * directive is told from an ordinary reply.
     */
    static boolean beginsWith(String line, String word) {
        return line.regionMatches(true, 0, word, 0, word.length());
    }
}
