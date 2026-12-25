package com.github.oinsio.gnomish.app.port.git;

import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.Optional;

/**
 * The outcome of {@code TaskBranchLocator#locate}: exactly one of a local branch, a
 * remote-tracking branch (already present or just narrow-fetched — callers do not need to tell
 * these apart, both are read the same way), "not found anywhere", "origin never answered", "origin
 * carries it and the fetch did not deliver it", or "refused by object validation".
 * Modeled as a sealed interface rather than a thrown exception because all of them are expected,
 * caller-decidable outcomes (a healthy task branch, a peer instance's in-progress task, a
 * merged-and-deleted branch, an origin that could not be asked), not defects — matching the
 * {@code BranchCreationResult} precedent in the adapter that implements this port.
 *
 * <p>Three outcomes carry a ref, {@link Local#ref()}, {@link OriginRead.Unobserved#ref()} and {@link
 * OriginRead.Undelivered#ref()}. All are fully-qualified ({@code refs/heads/...} / {@code
 * refs/remotes/origin/...}) rather than short names, so a caller can feed any of them directly into
 * {@code git show <ref>:<path>}. A location
 * observed at origin carries origin's pair and no ref, because a ref read again later may name
 * another commit than the one origin was seen at (design D8 of fix-torn-pair-read).
 *
 * <p>{@link NotFound} and {@link Unavailable} are the two halves of what was one outcome before
 * FR6 of harden-task-branch-contract: absence is a fact only origin can state, so a lookup that
 * never got an answer says so instead of borrowing absence's name — routing a duplicate branch
 * into existence is exactly what the conflation caused. {@link Refused} is the third failure,
 * split from {@link Unavailable} by FR5 of own-git-transfer-argv: origin answered and served the
 * branch, and git's own object validation would not accept what arrived — a fact about the
 * repository, never about the daemon. {@link Undelivered} is the fourth (FR15 of fix-torn-pair-read):
 * origin answered and carries the branch, and the fetch failed all the same, so it is no outage of
 * origin either.
 *
 * <p>Implements FR8, FR13 of add-git-workflow; FR6 of harden-task-branch-contract; FR5 of
 * own-git-transfer-argv; FR20 of harden-verification-integrity; FR5, FR9, FR14, FR15
 * of fix-torn-pair-read.
 */
public sealed interface BranchLocation {

    /**
     * The task branch exists as a local branch in the clone; no fetch was performed.
     *
     * @param ref the fully-qualified local ref, e.g. {@code refs/heads/gnomish/PROJ-42}
     */
    record Local(String ref) implements BranchLocation {}

    /**
     * The task branch exists only as a remote-tracking ref — either it was already present
     * (fetched by a prior run, or by anyone's plain {@code git fetch}) or {@code
     * TaskBranchLocator#locate} performed the narrow fetch itself. {@code origin} says which
     * (design D24 of harden-verification-integrity): a ref this locate's own touchpoint fetch
     * observed carries origin's pair; a present ref the fetch did not refresh is a copy with no
     * date, which a reader may show and says so, and which no write path adopts or decides on.
     *
     * @param origin whether origin was observed, and what it held
     */
    record RemoteTracking(OriginRead origin) implements BranchLocation {

        /** Whether this locate's own touchpoint fetch observed origin's branch. */
        public boolean observed() {
            return origin instanceof OriginRead.Observed;
        }
    }

    /**
     * What the touchpoint fetch behind a {@link RemoteTracking} answer saw of origin.
     *
     * <p>Implements FR20 of harden-verification-integrity.
     */
    sealed interface OriginRead {

        /**
         * The fetch landed origin's branch whole. The two values are the pair that every reader of
         * the location and its adoption stand on, so nothing reads either of them again (design D4,
         * D8 of fix-torn-pair-read).
         *
         * @param tip origin's branch tip as the fetch landed it, the tip an adoption creates the head at
         * @param register the commit origin's factory register named in the same fetch report, or
         *     the clone's own registered commit when origin carried no register, or empty when
         *     neither has one
         */
        record Observed(String tip, Optional<String> register) implements OriginRead {}

        /**
         * The fetch did not deliver, and origin was not seen to carry the branch: it did not answer,
         * was not asked because the fetch was cut off, is not configured, or answered that it holds no
         * such branch. The tracking ref is whatever an earlier fetch left.
         *
         * @param ref the fully-qualified remote-tracking ref a display reader may show, e.g. {@code
         *     refs/remotes/origin/gnomish/PROJ-42}
         * @param reason why origin was not observed, quoting git's words through their exit
         */
        record Unobserved(String ref, UntrustedText reason) implements OriginRead {}

        /**
         * Origin answered that it carries the branch, and the fetch ran to its own exit and did not
         * deliver it; the tracking ref is whatever an earlier fetch left. It is no outage of origin
         * (design D13 of fix-torn-pair-read): a display reader shows the earlier copy and says why, and
         * a write path throws {@link BranchUndeliveredException}.
         *
         * @param ref the fully-qualified remote-tracking ref a display reader may show
         * @param reason what the fetch reported, quoting git's words through their exit
         */
        record Undelivered(String ref, UntrustedText reason) implements OriginRead {}
    }

    /**
     * The task branch exists neither locally, nor as a remote-tracking ref, nor on {@code origin}
     * — and {@code origin} itself confirmed the ref is missing (or there is no {@code origin} to
     * ask, so the clone's own refs are the whole truth). A legitimate outcome (e.g. a merged PR's
     * branch was deleted), not a defect. In a clone that still holds a tracking ref of a branch
     * origin no longer carries, the answer is {@link OriginRead.Unobserved} instead.
     */
    record NotFound() implements BranchLocation {}

    /**
     * The lookup could not establish whether the branch exists: the narrow fetch did not run to
     * its own exit, or it failed while {@code origin} could not be asked to confirm. Never
     * equivalent to {@link NotFound} — a caller that routes this to a fresh claim forks a second
     * branch for a task that already has one (FR6).
     *
     * <p>Only a contact with {@code origin} leads here, because the readers of this answer take it for
     * an outage of origin. A ref the clone itself could not read is thrown as {@link
     * BranchTipUnavailableException} (FR14 of fix-torn-pair-read).
     *
     * <p>The reason quotes git's own stderr, so it is {@link UntrustedText} rather than a
     * {@code String}: a remote speaks through that stream, and the sentence travels into
     * {@link BranchLocationUnavailableException}'s message, a log record and the abort diagnosis.
     * Carrying it typed is what keeps every one of those sinks taking an exit instead of the raw
     * bytes (FR1, FR2 of type-untrusted-text) — the same shape {@link DefaultBranchDiscovery} and
     * {@link BaseRefreshOutcome} already use in this package.
     *
     * @param reason what stopped the lookup, for the abort diagnosis and the repair log;
     *     credentials already scrubbed
     */
    record Unavailable(UntrustedText reason) implements BranchLocation {}

    /**
     * Origin answered that it carries the branch, the fetch ran to its own exit and did not deliver it,
     * and the clone holds no earlier copy. The usual cause is in the clone: a ref that names an object
     * the clone does not hold fails every fetch of new objects. It is no outage of origin, so no
     * reader opens an outage condition or releases a claim on it (FR15 of fix-torn-pair-read); a caller
     * throws {@link BranchUndeliveredException}. {@link OriginRead.Undelivered} is the same answer in a
     * clone that holds an earlier copy.
     *
     * @param reason what the fetch reported, quoting git's words through their exit
     */
    record Undelivered(UntrustedText reason) implements BranchLocation {}

    /**
     * Origin served the task branch and the fetch refused it: an object in the branch's history
     * failed git's validation, so the branch cannot be read into this clone at all. A task-level
     * refusal — the next fetch reads the same objects, so no retry and no infrastructure budget
     * applies; the task parks with the report for a human, and the outage accounting never sees it
     * (NFR-R1 of own-git-transfer-argv).
     *
     * @param report one operator-facing paragraph naming the branch, the validation message id and
     *     the object git refused; carried as {@link UntrustedText} because the id and the object
     *     are git's words about content a gnome or a remote authored, quoted through an exit
     */
    record Refused(UntrustedText report) implements BranchLocation {}
}
