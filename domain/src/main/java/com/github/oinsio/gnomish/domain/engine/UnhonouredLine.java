package com.github.oinsio.gnomish.domain.engine;

/**
 * The line a reply opens with that meant a directive its decision does not carry, handed back by {@link
 * DecisionBuilder#answering} so that the caller's layer reports it. Each kind is a directive a human can
 * give; a reply carries at most one, so at most one line is reported.
 *
 * <p>The text is the human's, verbatim and unbounded, the whitespace around it dropped. The caller
 * carries it as untrusted text and bounds it at its exit.
 *
 * <p>Implements FR8, FR9 of add-decision-arbiter; FR10, NFR-S2 of add-signal-transitions.
 */
public sealed interface UnhonouredLine {

    /** The line as read. */
    String line();

    /**
     * A line that begins with {@code supersedes}, letter case ignored, and is not {@code Supersedes:
     * #<n>} naming an earlier record: {@code #0}, {@code #01}, {@code Supersedes:#1}, text after the
     * number, a number past the records.
     */
    record OfSupersede(String line) implements UnhonouredLine {}

    /**
     * A line that begins with {@code signal}, letter case ignored, and gives no signal: it is not the
     * line of {@link SignalLine}, or it names a signal the law holds no rule for at the task's stage
     * that allows the source {@code human}.
     */
    record OfSignal(String line) implements UnhonouredLine {}
}
