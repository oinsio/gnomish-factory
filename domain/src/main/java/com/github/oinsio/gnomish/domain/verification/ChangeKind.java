package com.github.oinsio.gnomish.domain.verification;

/**
 * How an attempt changed a repository path against the task base: the change kind a protected
 * change names (FR3, FR4, NFR-O1 of harden-verification-integrity; design D3). A rename is the
 * deletion of one path and the addition of another.
 *
 * <p>Kept in sync with {@code com.github.oinsio.gnomish.executorcontract.ChangeKind}: the same three
 * kinds, each with exactly one counterpart on the wire, mapped by {@code ProtectedChangesWire} in
 * {@code :bootstrap} ({@code :domain} does not see {@code :executor-contract}, so the reference is by
 * name; design D3, D8 of harden-verification-integrity).
 *
 * <p>Implements FR3, FR4 of harden-verification-integrity.
 */
public enum ChangeKind {
    /** The path did not exist at the base and exists in the attempt. */
    ADDED,
    /** The path exists at both, with different content or mode. */
    MODIFIED,
    /** The path existed at the base and is gone from the attempt. */
    DELETED
}
