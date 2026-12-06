package com.github.oinsio.gnomish.domain.verification;

import java.util.List;

/**
 * The matching half of the protected-glob grammar ({@link ProtectedGlob}; design D8,
 * {@code ProtectedPathMatcher} row as amended 2026-12-04): whether a glob protects a
 * repository-relative path. A glob protects a path when it matches the path or one of its ancestor
 * directories, so {@code src/test}, {@code src/test/**} and {@code src/*} all protect
 * {@code src/test/a/B.groovy}.
 *
 * <p>Both levels use the greedy wildcard walk with one backtrack point: over segments with
 * {@code **} as the wildcard, inside a segment over code points with {@code *} as the wildcard and
 * {@code ?} as exactly one code point. Each walk is linear in its input per backtrack, so no glob
 * a law declares can make a match exponential.
 *
 * <p>Implements FR2 of harden-verification-integrity.
 */
final class GlobMatch {

    private static final int ANY_CHARACTERS = '*';
    private static final int ONE_CHARACTER = '?';

    private GlobMatch() {}

    /**
     * Whether {@code glob} protects {@code path}.
     *
     * @param glob the glob
     * @param path a normalized repository-relative path, {@code /}-separated
     * @return whether the glob matches the path or one of its ancestor directories
     */
    static boolean protects(ProtectedGlob glob, String path) {
        String[] names = path.split("/", -1);
        for (int end = 1; end <= names.length; end++) {
            if (matchesPrefix(glob.segments(), names, end)) {
                return true;
            }
        }
        return false;
    }

    /** Whether the glob's segments match exactly the first {@code end} names of the path. */
    private static boolean matchesPrefix(List<String> segments, String[] names, int end) {
        int segment = 0;
        int name = 0;
        int star = -1;
        int resume = 0;
        while (name < end) {
            if (segment < segments.size() && segments.get(segment).equals(ProtectedGlob.ANY_SEGMENTS)) {
                star = segment++;
                resume = name;
            } else if (segment < segments.size() && matchesName(segments.get(segment), names[name])) {
                segment++;
                name++;
            } else if (star >= 0) {
                segment = star + 1;
                name = ++resume;
            } else {
                return false;
            }
        }
        while (segment < segments.size() && segments.get(segment).equals(ProtectedGlob.ANY_SEGMENTS)) {
            segment++;
        }
        return segment == segments.size();
    }

    /** Whether one glob segment (no {@code **}) matches one path name exactly. */
    private static boolean matchesName(String segment, String name) {
        int[] pattern = segment.codePoints().toArray();
        int[] text = name.codePoints().toArray();
        int at = 0;
        int read = 0;
        int star = -1;
        int resume = 0;
        while (read < text.length) {
            if (at < pattern.length && pattern[at] == ANY_CHARACTERS) {
                star = at++;
                resume = read;
            } else if (at < pattern.length && (pattern[at] == ONE_CHARACTER || pattern[at] == text[read])) {
                at++;
                read++;
            } else if (star >= 0) {
                at = star + 1;
                read = ++resume;
            } else {
                return false;
            }
        }
        while (at < pattern.length && pattern[at] == ANY_CHARACTERS) {
            at++;
        }
        return at == pattern.length;
    }
}
