package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.pipeline.Signal;
import com.github.oinsio.gnomish.domain.pipeline.SignalGrammar;

/**
 * The line by which a human's reply gives a signal, {@code Signal: <name>} (design D9, D16 of
 * add-signal-transitions). It is the one spelling of that line: {@link #spell} writes it for the
 * reports that offer a human the signals of a stage, and {@link #read} reads it from a reply, so the
 * printed text and the read text are one.
 *
 * <p>The line read is the reply's first non-blank line, the whitespace around it dropped ({@link
 * ReplyOpening#lineOf}). Three readings follow:
 *
 * <ul>
 *   <li>{@link Names}: the line is {@code Signal: } followed by a name {@link SignalGrammar} admits,
 *       and nothing else. Whether the law holds a rule for the signal is not judged here: {@link
 *       DecisionBuilder#answering}, the one reader, asks {@link Advancement#holds}.
 *   <li>{@link Mistyped}: the line begins with the word {@code signal}, letter case ignored, and is not
 *       that line: another letter case, a missing or a second space, a name outside the grammar, text
 *       after the name. The caller's layer reports it instead of recording one more decision without
 *       a word.
 *   <li>{@link Absent}: any other line, or a reply with no non-blank line.
 * </ul>
 *
 * <p>Implements FR10, NFR-S2 of add-signal-transitions.
 */
public sealed interface SignalLine {

    /** The form of the line in words, for a text that tells its reader what the line looks like. */
    String FORM = "Signal: <name>";

    /** What the line begins with, before the signal's name. */
    String LEAD = "Signal: ";

    /** The word a mistyped line begins with, compared with letter case ignored. */
    String WORD = "signal";

    /** The reply does not open with the word: it is read as before. */
    record Absent() implements SignalLine {}

    /**
     * The reply opens with the line.
     *
     * @param signal the signal the line names
     * @param line the line as read, the whitespace around it dropped
     */
    record Names(Signal signal, String line) implements SignalLine {}

    /**
     * The reply opens with the word but not with the line.
     *
     * @param line the line as read, the whitespace around it dropped
     */
    record Mistyped(String line) implements SignalLine {}

    /**
     * The line that gives {@code signal}. A signal's name follows {@link SignalGrammar}, so the line
     * holds no character a report's exit would rewrite.
     *
     * @param signal the signal to give; never null
     * @return the line {@link #read} reads back as {@code signal}
     */
    static String spell(Signal signal) {
        return LEAD + signal.name();
    }

    /**
     * Reads what the reply's first non-blank line is.
     *
     * @param reply the human's reply, verbatim
     * @return the reading; never null
     */
    static SignalLine read(String reply) {
        String line = ReplyOpening.lineOf(reply);
        if (line.startsWith(LEAD)) {
            String name = line.substring(LEAD.length());
            if (SignalGrammar.admits(name)) {
                return new Names(new Signal(name), line);
            }
        }
        return ReplyOpening.beginsWith(line, WORD) ? new Mistyped(line) : new Absent();
    }
}
