package com.github.oinsio.gnomish.app.port.git;

import com.github.oinsio.gnomish.untrustedtext.UntrustedText;

/**
 * What one base refresh established: the commit the task branch may start from, or which of the two
 * failure classes stopped it.
 *
 * <p>The split between {@link Refused} and {@link Unavailable} is the whole point of the type, and
 * it is drawn <em>by cause, never by the step that observed it</em> (FR9). A ref origin does not
 * hold, a local tag diverging from origin's, a remote that refuses fetch-by-SHA, and a name origin
 * holds as both a branch and a tag are deterministic facts: re-asking cannot change them, so they
 * park the task with a report and cost the daemon nothing. A fetch that failed while origin answers is
 * refused the same way, whether origin refused to serve it or the clone could not store it (FR15 of
 * fix-torn-pair-read). A remote that never answered is the
 * infrastructure class: it is retried, and when it stays silent it releases the claim and opens the
 * remote outage gate without burning a stage attempt.
 *
 * <p>A ref the clone itself could not read is no outcome of a refresh. It is thrown as {@link
 * BranchTipUnavailableException}, because it says nothing of the base or of origin (design D11 of
 * fix-torn-pair-read).
 *
 * <p>Implements FR6, FR9 of add-base-ref-resolution; FR14, FR15 of
 * fix-torn-pair-read.
 */
public sealed interface BaseRefreshOutcome {

    /**
     * The base is present and fresh; the task branch may be created from {@link #commit()}.
     *
     * @param ref the resolved base ref as the decision named it
     * @param commit the commit it resolves to, read back from the destination ref or the object
     *     itself — never from {@code FETCH_HEAD}
     * @param kind the namespace origin holds it in
     * @param contact whether this refresh reached origin or was served by the clone alone — the
     *     fact the remote outage gate reads, set by the adapter at the path it took (FR1 of
     *     signal-outage-gate-on-origin-contact)
     */
    record Refreshed(String ref, String commit, BaseRefKind kind, OriginContact contact)
            implements BaseRefreshOutcome {}

    /**
     * A deterministic refusal: the task parks with this report, no stage attempt burned, and no
     * amount of retrying would change the answer.
     *
     * @param refusal the ref and what stood in the way, with its remedy
     */
    record Refused(BaseRefusal refusal) implements BaseRefreshOutcome {}

    /**
     * The remote never answered, so the base's freshness could not be established. Fail-closed: no
     * branch is created. Retried under the adapter's bounded git retry; charged to the daemon. Only a
     * contact with origin leads here (FR14 of fix-torn-pair-read).
     *
     * @param reason one sentence naming what the invocation did, credentials already scrubbed
     */
    record Unavailable(UntrustedText reason) implements BaseRefreshOutcome {}
}
