package com.github.oinsio.gnomish.executorcontract;

import java.util.Objects;

/**
 * One protected path the attempt changed, an entry of a {@code verdict} request's {@code
 * roleInputs.protectedChanges}: the path, the law's glob that protects it, and how it changed. Wire
 * shape: {@code {"path", "glob", "kind"}}.
 *
 * <p>Implements FR4, NFR-O1 of harden-verification-integrity.
 *
 * @param path the changed path, relative to the repository root; never blank
 * @param glob the first {@code protected:} glob of the law that matches it; never blank
 * @param kind how it changed; never null
 */
public record ProtectedChange(String path, String glob, ChangeKind kind) {

    /** Refuses a blank path or glob and an unknown or absent kind. */
    public ProtectedChange {
        WireChecks.nonBlank(
                Objects.requireNonNull(path, "roleInputs.protectedChanges[].path is absent"),
                "roleInputs.protectedChanges[].path");
        WireChecks.nonBlank(
                Objects.requireNonNull(glob, "roleInputs.protectedChanges[].glob is absent"),
                "roleInputs.protectedChanges[].glob");
        Objects.requireNonNull(kind, "roleInputs.protectedChanges[].kind is unknown or absent");
    }
}
