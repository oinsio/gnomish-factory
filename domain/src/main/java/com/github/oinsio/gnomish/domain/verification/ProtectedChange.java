package com.github.oinsio.gnomish.domain.verification;

/**
 * One protected path the attempt changed: the path, the first declared glob that protects it, and
 * the change kind (FR3, FR4, NFR-O1 of harden-verification-integrity; design D3).
 *
 * <p>Implements FR3, FR4 of harden-verification-integrity.
 *
 * @param path the changed path
 * @param glob the first declared glob that matched the path or one of its ancestor directories
 * @param kind how the attempt changed it
 */
public record ProtectedChange(String path, ProtectedGlob glob, ChangeKind kind) {}
