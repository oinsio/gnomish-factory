package com.github.oinsio.gnomish.domain.verification;

import java.util.List;

/**
 * The protected paths an attempt changed, in the order of the changed-path list they were found
 * in (design D3, D8): the one list {@code diff-scope} fails on and every {@code verdict} request
 * carries as {@code roleInputs.protectedChanges}. Only {@link ProtectedPathMatcher} computes it.
 *
 * <p>Implements FR3, FR4 of harden-verification-integrity.
 *
 * @param entries the protected changes; immutable
 */
public record ProtectedChanges(List<ProtectedChange> entries) {

    public ProtectedChanges {
        entries = List.copyOf(entries);
    }
}
