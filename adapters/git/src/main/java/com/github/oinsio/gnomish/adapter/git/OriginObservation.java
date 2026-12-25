package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.Optional;

/**
 * What one touchpoint fetch saw of origin's pair (design D24 of harden-verification-integrity):
 * {@link TouchpointFetch} is its one producer, and every decision that writes a task's branch or
 * register from origin's state takes it rather than reading the clone's tracking names, which are
 * copies with no date — an operator's or an IDE's plain {@code git fetch} moves the tracking branch
 * and never the tracking register, and a failed touchpoint fetch leaves both where they were.
 *
 * <p>Implements FR20 of harden-verification-integrity.
 */
sealed interface OriginObservation {

    /**
     * One advertisement of origin landed whole ({@code --atomic}).
     *
     * @param tip origin's task branch tip, as this fetch landed it
     * @param register origin's register as this fetch landed it, or empty when origin answered that
     *     it carries none — never because a read failed
     */
    record Observed(String tip, Optional<String> register) implements OriginObservation {}

    /**
     * The transfer did not run to a zero exit for any reason other than origin carrying no
     * register, or it exited zero without reporting each ref it was asked for (design D2 of
     * fix-torn-pair-read): nothing in the clone's tracking names is evidence of origin's pair.
     *
     * @param fetch the last fetch that ran, for the caller's own classification of the failure
     */
    record Unobserved(GitCommandResult fetch) implements OriginObservation {

        /** Why origin was not observed, as factory prose quoting git's words through their exit. */
        UntrustedText why() {
            return fetch.failureDetail("touchpoint fetch");
        }
    }
}
