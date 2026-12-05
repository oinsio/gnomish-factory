package com.github.oinsio.gnomish.app.port.git;

import com.github.oinsio.gnomish.domain.verification.ProtectedChanges;
import com.github.oinsio.gnomish.domain.verification.ProtectedPathMatcher;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The run's one source of what the current attempt changed, together with the law's one matcher of
 * its protected paths (design D2 as amended 2026-12-04, D3 and D8 of harden-verification-integrity):
 * built once per run at the run's assembly and handed to both readers, the {@code diff-scope}
 * built-in and the assembly of every {@code verdict} request's protected changes. Both take a
 * listing to its protected changes through {@link #protectedIn}, the one step between them, so the
 * list one fails on is by construction the list the other carries.
 *
 * <p>Implements FR3, FR4, NFR-R2 of harden-verification-integrity.
 */
public final class ProtectedAttemptChanges {

    private final AttemptChangesSource source;
    private final ProtectedPathMatcher matcher;

    /**
     * @param source the run's one attempt-changes source; never null
     * @param matcher the law's matcher over its {@code protected:} globs; never null
     */
    public ProtectedAttemptChanges(AttemptChangesSource source, ProtectedPathMatcher matcher) {
        this.source = source;
        this.matcher = matcher;
    }

    /**
     * What the current attempt changed, for a reader that judges the whole listing.
     *
     * @return the source's answer, read anew; never null
     */
    public AttemptChanges current() {
        return source.current();
    }

    /**
     * The protected changes of {@code listed}: the one step from a listing to what the law protects.
     *
     * @param listed the attempt's changes over its range; never null
     * @return each listed path a glob protects, with the first such glob and its change kind
     */
    public ProtectedChanges protectedIn(AttemptChanges.Listed listed) {
        return matcher.match(listed.paths());
    }

    /**
     * The protected changes of the current attempt, as a {@code verdict} request carries them. A law
     * with no {@code protected:} glob protects nothing, and the source is not asked; otherwise an
     * attempt whose changes cannot be read has an unknown list, never an empty one (D2 item 5).
     *
     * @return the list, or why it is unknown; never null
     */
    public Read read() {
        if (matcher.declaresNone()) {
            return new Read.Known(new ProtectedChanges(List.of()));
        }
        return switch (source.current()) {
            case AttemptChanges.Listed listed -> new Read.Known(protectedIn(listed));
            case AttemptChanges.NoRange ignored ->
                new Read.Unknown("this run has no attempt range: it has no attempt commit and no task base", null);
            case AttemptChanges.Unreadable unreadable ->
                new Read.Unknown("the attempt range cannot be read", unreadable.reason());
        };
    }

    /** The protected changes of the current attempt, or why they are unknown. */
    public sealed interface Read {

        /**
         * The list is known.
         *
         * @param changes the protected changes, possibly none; never null
         */
        record Known(ProtectedChanges changes) implements Read {}

        /**
         * The list is unknown.
         *
         * @param why the factory's sentence naming why; never blank
         * @param details what the source captured, or {@code null} when it captured nothing
         */
        record Unknown(String why, @Nullable UntrustedText details) implements Read {}
    }
}
