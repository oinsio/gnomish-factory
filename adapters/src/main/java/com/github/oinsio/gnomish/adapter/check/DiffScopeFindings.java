package com.github.oinsio.gnomish.adapter.check;

import com.github.oinsio.gnomish.app.port.git.AttemptChanges;
import com.github.oinsio.gnomish.app.port.git.ProtectedAttemptChanges;
import com.github.oinsio.gnomish.domain.verification.ChangeKind;
import com.github.oinsio.gnomish.domain.verification.ProtectedChange;
import com.github.oinsio.gnomish.executorcontract.SarifLevel;
import com.github.oinsio.gnomish.executorcontract.SarifResult;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * The findings of the {@code diff-scope} built-in over one listed attempt (FR3, NFR-O1, UX1 of
 * harden-verification-integrity; design D2 as amended 2026-12-04): the listing's protected changes,
 * taken through the run's {@link ProtectedAttemptChanges#protectedIn} — the step the {@code verdict}
 * requests' protected changes take too (D3) — one result per protected path, reading "protected path
 * changed: &lt;path&gt; (by &lt;glob&gt;)" with the path as its location and the change kind as its
 * details. A protected change is an {@code error} unless the stage allows protected changes, when it
 * is a {@code note}; a deletion is an {@code error} regardless — a moved file is a deletion and an
 * addition, since renames are not detected. Above a declared cap, one more {@code error} names the
 * changed line count and the cap. The verdict is the engine's, from the levels against the check's
 * threshold. Pure.
 *
 * <p>Implements FR3, NFR-O1, UX1, M1 of harden-verification-integrity.
 */
final class DiffScopeFindings {

    private final ProtectedAttemptChanges changes;
    private final boolean allowsProtected;

    /**
     * @param changes the run's attempt changes with the law's matcher over its protected globs; never
     *     null
     * @param allowsProtected whether the judged stage declares {@code allows-protected}
     */
    DiffScopeFindings(ProtectedAttemptChanges changes, boolean allowsProtected) {
        this.changes = changes;
        this.allowsProtected = allowsProtected;
    }

    /**
     * The results for {@code listed}.
     *
     * @param listed the attempt's changes over its range; never null
     * @param cap the declared cap on the changed lines, or empty for none
     * @return one result per protected change in the listing's order, then the cap's when exceeded;
     *     immutable, possibly empty
     */
    List<SarifResult> of(AttemptChanges.Listed listed, OptionalLong cap) {
        List<SarifResult> results = new ArrayList<>();
        for (ProtectedChange change : changes.protectedIn(listed).entries()) {
            results.add(new SarifResult(
                    null,
                    level(change.kind()),
                    UntrustedText.branchDocument("protected path changed: %s (by %s)"
                            .formatted(change.path(), change.glob().text())),
                    UntrustedText.branchDocument(change.path()),
                    null,
                    Optional.empty(),
                    UntrustedText.factory("change: " + change.kind().name().toLowerCase(Locale.ROOT))));
        }
        if (cap.isPresent() && listed.changedLines() > cap.getAsLong()) {
            results.add(new SarifResult(
                    null,
                    SarifLevel.ERROR,
                    UntrustedText.factory("the attempt changes %d lines, above the cap of %d (%s)"
                            .formatted(listed.changedLines(), cap.getAsLong(), DiffScopeSettings.MAX_CHANGED_LINES)),
                    null,
                    null,
                    Optional.empty(),
                    null));
        }
        return List.copyOf(results);
    }

    private SarifLevel level(ChangeKind kind) {
        return allowsProtected && kind != ChangeKind.DELETED ? SarifLevel.NOTE : SarifLevel.ERROR;
    }
}
