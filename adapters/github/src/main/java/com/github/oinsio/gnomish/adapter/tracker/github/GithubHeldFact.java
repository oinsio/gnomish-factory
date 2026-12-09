package com.github.oinsio.gnomish.adapter.tracker.github;

import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity;
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * The held fact of a ready task on GitHub (FR9 of add-subscription-limit-gate, design D7): the
 * condition the newest {@link GithubMarkerKind#HELD} marker names while no claim followed it. Pure
 * over the candidates the ready listing already parsed from its one comments read, so the fact
 * costs no request (NFR-P1).
 *
 * <p>"A claim followed" is judged by identity, never by presence (crash-consistency.md, item 13).
 * On GitHub a claim comment does not stay in the thread: the reaper deletes the one it removes, and
 * a dead footprint after a boundary too, so a claim that followed the held marker may be gone by the
 * time the task is listed again. What stays is its epoch — the claim comment's own id, which GitHub
 * assigns in increasing order ({@link GithubClaimComment#versionOf}). So a claim followed the held
 * marker when a comment after it is a claim, or names a tenure whose epoch is greater than the held
 * comment's own id: an ordinary write stamped with that tenure's epoch, or a stale-claim removal
 * scoped by the epoch of the claim it removed. The held marker's own tenure began before it, so its
 * removal, abort or park never clears it.
 *
 * <p>Implements FR9, FR16, NFR-P1 of add-subscription-limit-gate.
 */
final class GithubHeldFact {

    /** A removal's scope is the removed claim's comment id: decimal digits that fit a {@code long}. */
    private static final Pattern EPOCH = Pattern.compile("[0-9]{1,18}");

    private GithubHeldFact() {}

    /**
     * The held fact of a parsed thread.
     *
     * @param comments the issue's parsed marker-bearing comments, in posting order; never null
     * @return the condition of the newest held marker no claim followed, or {@code null}
     */
    static @Nullable ConditionIdentity of(List<GithubClaimComment.Candidate> comments) {
        for (int i = comments.size() - 1; i >= 0; i--) {
            GithubClaimComment.Candidate candidate = comments.get(i);
            if (candidate.marker().kind() == GithubMarkerKind.HELD) {
                return claimFollowed(comments, i) ? null : candidate.marker().held();
            }
        }
        return null;
    }

    private static boolean claimFollowed(List<GithubClaimComment.Candidate> comments, int held) {
        long heldId = comments.get(held).id();
        for (int i = held + 1; i < comments.size(); i++) {
            ParsedMarker marker = comments.get(i).marker();
            if (marker.kind() == GithubMarkerKind.CLAIM || tenureOf(marker) > heldId) {
                return true;
            }
        }
        return false;
    }

    /**
     * The epoch of the tenure a marker names, or {@code 0} — below every comment id — when it names
     * none: a claimless write, or a scope that is not an epoch.
     */
    private static long tenureOf(ParsedMarker marker) {
        ClaimEpoch stamped = marker.epoch();
        if (stamped != null) {
            return stamped.token();
        }
        if (marker.kind() != GithubMarkerKind.STALE_CLAIM_REMOVED) {
            return 0;
        }
        String scope = GithubMarkerWriter.scopeOf(marker);
        return scope != null && EPOCH.matcher(scope).matches() ? Long.parseLong(scope) : 0;
    }
}
