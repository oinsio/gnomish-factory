package com.github.oinsio.gnomish.domain.verification;

/**
 * One path the attempt changed against the task base, with its change kind: what a
 * {@link ProtectedPathMatcher} judges (design D8).
 *
 * <p>Implements FR3, FR4 of harden-verification-integrity.
 *
 * @param path the normalized repository-relative path, {@code /}-separated
 * @param kind how the attempt changed it
 */
public record ChangedPath(String path, ChangeKind kind) {}
