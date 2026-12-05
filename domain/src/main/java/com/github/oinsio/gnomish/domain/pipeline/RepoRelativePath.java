package com.github.oinsio.gnomish.domain.pipeline;

/**
 * The one lexical rule for a repository-relative path a law declares but the loader never reads:
 * a pin path (FR16 of add-sandbox-core) and a {@code protected:} glob (FR2 of
 * harden-verification-integrity). Such a path is judged by its text alone, since it points outside
 * {@code .gnomish/} by design; a malformed one could never match a repository object, so it would
 * pass a pin or protect nothing in silence.
 *
 * <p>Implements FR16 of add-sandbox-core; FR2 of harden-verification-integrity.
 */
public final class RepoRelativePath {

    private RepoRelativePath() {}

    /**
     * True when {@code path} is a non-blank, relative path whose every {@code /}-delimited segment
     * is neither {@code .} nor {@code ..}: no leading {@code /} (absolute), no traversal. Purely
     * lexical, POSIX {@code /} separators; a glob's wildcards are ordinary segment text here.
     *
     * @param path the declared path or glob; never null
     * @return whether the path is in normalized relative form
     */
    public static boolean isNormalized(String path) {
        if (path.isBlank() || path.startsWith("/")) {
            return false;
        }
        for (String segment : path.split("/", -1)) {
            if (segment.equals(".") || segment.equals("..")) {
                return false;
            }
        }
        return true;
    }
}
