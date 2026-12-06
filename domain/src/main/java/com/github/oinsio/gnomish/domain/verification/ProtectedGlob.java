package com.github.oinsio.gnomish.domain.verification;

import com.github.oinsio.gnomish.domain.pipeline.RepoRelativePath;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * A {@code protected:} glob of the law that the factory's one glob grammar has read (design D8,
 * {@code ProtectedPathMatcher} row as amended 2026-12-04). {@link #parse} is the one way to make
 * one, so a law model, a loader or a matcher cannot hold a glob the grammar did not read.
 *
 * <p>The grammar:
 *
 * <ul>
 *   <li>a glob is a normalized relative path ({@link RepoRelativePath#isNormalized}) of
 *       {@code /}-separated, non-empty segments;</li>
 *   <li>a segment that is exactly {@code **} stands for zero or more whole segments;</li>
 *   <li>inside any other segment {@code *} stands for zero or more characters and {@code ?} for
 *       exactly one, neither crossing {@code /};</li>
 *   <li>every other character stands for itself, compared exactly (no case folding, no Unicode
 *       normalization);</li>
 *   <li>{@code [}, {@code ]}, {@code {}, {@code }}, {@code \} and a {@code **} joined to other
 *       text in its segment are reserved and refused, so a law written for another dialect fails
 *       loudly and the grammar can grow without changing a loaded law's meaning. A file whose
 *       name holds a reserved character is named with {@code ?} in its place.</li>
 * </ul>
 *
 * <p>Equality is by the glob's text.
 *
 * <p>Implements FR2 of harden-verification-integrity.
 */
public final class ProtectedGlob {

    static final String ANY_SEGMENTS = "**";
    private static final String RESERVED = "[]{}\\";

    private final String text;
    private final List<String> segments;

    private ProtectedGlob(String text, List<String> segments) {
        this.text = text;
        this.segments = segments;
    }

    /**
     * What the grammar made of a declared glob: a value, or a refusal with its reason.
     *
     * <p>Implements FR2 of harden-verification-integrity.
     */
    public sealed interface Parsed {

        /**
         * The grammar read the glob.
         *
         * @param glob the glob as read
         */
        record Accepted(ProtectedGlob glob) implements Parsed {}

        /**
         * The grammar refused the glob.
         *
         * @param reason why, naming the offending character or segment where there is one
         */
        record Refused(String reason) implements Parsed {}
    }

    /**
     * Reads {@code text} by the grammar.
     *
     * @param text the declared glob; never null
     * @return the glob, or the refusal with its reason
     */
    public static Parsed parse(String text) {
        if (!RepoRelativePath.isNormalized(text)) {
            return new Parsed.Refused(
                    "a protected glob must be a normalized relative path with no absolute prefix and no '.'/'..' segments");
        }
        List<String> segments = List.of(text.split("/", -1));
        for (String segment : segments) {
            if (segment.isEmpty()) {
                return new Parsed.Refused("an empty segment is refused; segments are separated by a single '/'");
            }
            for (int at = 0; at < segment.length(); at++) {
                char character = segment.charAt(at);
                if (RESERVED.indexOf(character) >= 0) {
                    return new Parsed.Refused(
                            "'%c' is reserved in a protected glob; name such a file with '?' in its place"
                                    .formatted(character));
                }
            }
            if (!segment.equals(ANY_SEGMENTS) && segment.contains(ANY_SEGMENTS)) {
                return new Parsed.Refused(
                        "'**' joined to other text in segment '%s' is reserved; '**' must be a whole segment"
                                .formatted(segment));
            }
        }
        return new Parsed.Accepted(new ProtectedGlob(text, segments));
    }

    /**
     * The glob as declared.
     *
     * @return the text
     */
    public String text() {
        return text;
    }

    /** The glob's segments, in order; read by {@link GlobMatch} only. */
    List<String> segments() {
        return segments;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof ProtectedGlob glob && glob.text.equals(text);
    }

    @Override
    public int hashCode() {
        return text.hashCode();
    }

    @Override
    public String toString() {
        return text;
    }
}
