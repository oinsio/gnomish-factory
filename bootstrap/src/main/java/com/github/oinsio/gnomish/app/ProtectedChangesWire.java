package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.domain.verification.ChangeKind;
import com.github.oinsio.gnomish.domain.verification.ProtectedChange;
import com.github.oinsio.gnomish.domain.verification.ProtectedChanges;
import java.util.List;

/**
 * The protected changes of an attempt in the wire form a {@code verdict} request carries them, {@code
 * roleInputs.protectedChanges} (design D3 of harden-verification-integrity): one entry per protected
 * path, in the matcher's order, with the glob's text and the change kind's wire token. The one place
 * the domain's {@link ChangeKind} meets the contract's, {@code :domain} not seeing {@code
 * :executor-contract}: the switch is exhaustive, so a kind added on one side only fails to compile.
 *
 * <p>Implements FR4, NFR-O1 of harden-verification-integrity.
 */
final class ProtectedChangesWire {

    private ProtectedChangesWire() {}

    /**
     * The wire entries of {@code changes}.
     *
     * @param changes the attempt's protected changes; never null
     * @return their wire entries, in order; immutable, possibly empty
     */
    static List<com.github.oinsio.gnomish.executorcontract.ProtectedChange> of(ProtectedChanges changes) {
        return changes.entries().stream().map(ProtectedChangesWire::entry).toList();
    }

    private static com.github.oinsio.gnomish.executorcontract.ProtectedChange entry(ProtectedChange change) {
        return new com.github.oinsio.gnomish.executorcontract.ProtectedChange(
                change.path(), change.glob().text(), kind(change.kind()));
    }

    /**
     * The contract's counterpart of {@code kind}.
     *
     * @param kind the domain's change kind; never null
     * @return the same kind on the wire; never null
     */
    static com.github.oinsio.gnomish.executorcontract.ChangeKind kind(ChangeKind kind) {
        return switch (kind) {
            case ADDED -> com.github.oinsio.gnomish.executorcontract.ChangeKind.ADDED;
            case MODIFIED -> com.github.oinsio.gnomish.executorcontract.ChangeKind.MODIFIED;
            case DELETED -> com.github.oinsio.gnomish.executorcontract.ChangeKind.DELETED;
        };
    }
}
