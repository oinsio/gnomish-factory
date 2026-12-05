package com.github.oinsio.gnomish.gitobjects;

/**
 * One path that differs between two commits' trees, as {@link GitObjects#listChanges} reports it:
 * the path, how it changed, and the lines its text gained and lost. Renames are not detected, so a
 * moved file is two entries, a deletion and an addition (design D2 as amended 2026-12-04 of
 * harden-verification-integrity).
 *
 * <p>The kinds are git's own and stay in this leaf: the domain's change kind is mapped from them by
 * the one caller that reads the listing for an attempt, since this module sees no domain type.
 *
 * <p>Implements FR3, FR4 of harden-verification-integrity.
 *
 * @param path the repository-relative path, {@code /}-separated, as git recorded it
 * @param kind how the second tree changed the path against the first
 * @param added the lines the path gained; zero for a binary change
 * @param removed the lines the path lost; zero for a binary change
 */
public record TreeChange(String path, Kind kind, long added, long removed) {

    /** How a path changed between two trees. */
    public enum Kind {
        /** The path is in the second tree only. */
        ADDED,
        /** The path is in both, with different content, mode or type. */
        MODIFIED,
        /** The path is in the first tree only. */
        DELETED
    }
}
