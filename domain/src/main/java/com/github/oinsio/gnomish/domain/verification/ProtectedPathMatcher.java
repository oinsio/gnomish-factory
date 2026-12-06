package com.github.oinsio.gnomish.domain.verification;

import java.util.ArrayList;
import java.util.List;

/**
 * The one matcher of the law's protected paths (design D8, {@code ProtectedPathMatcher} row as
 * amended 2026-12-04): built from {@link ProtectedGlob} values only, so it cannot hold a glob the
 * grammar did not read. A path is protected when a glob matches it or one of its ancestor
 * directories; the entry names the first declared glob that did. {@code diff-scope} and the
 * {@code verdict} request assembly take it from the law model, so the list one fails on is the
 * list the other carries.
 *
 * <p>Implements FR2, FR3, FR4 of harden-verification-integrity.
 */
public final class ProtectedPathMatcher {

    private final List<ProtectedGlob> globs;

    /**
     * @param globs the law's protected globs, in declaration order
     */
    public ProtectedPathMatcher(List<ProtectedGlob> globs) {
        this.globs = List.copyOf(globs);
    }

    /**
     * Whether the law declares no protected glob: then no path is protected, and a reader that needs
     * only the protected changes need not read the attempt's changes at all (design D2 as amended
     * 2026-12-04, item 2, of harden-verification-integrity).
     *
     * @return {@code true} when the matcher holds no glob
     */
    public boolean declaresNone() {
        return globs.isEmpty();
    }

    /**
     * The protected changes among {@code changes}, in their order.
     *
     * @param changes the paths the attempt changed, with their change kinds
     * @return each changed path some glob protects, with the first such glob and its change kind
     */
    public ProtectedChanges match(List<ChangedPath> changes) {
        List<ProtectedChange> found = new ArrayList<>();
        for (ChangedPath change : changes) {
            for (ProtectedGlob glob : globs) {
                if (GlobMatch.protects(glob, change.path())) {
                    found.add(new ProtectedChange(change.path(), glob, change.kind()));
                    break;
                }
            }
        }
        return new ProtectedChanges(found);
    }
}
