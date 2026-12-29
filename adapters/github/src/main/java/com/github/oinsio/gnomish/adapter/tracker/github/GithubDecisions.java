package com.github.oinsio.gnomish.adapter.tracker.github;

import com.github.oinsio.gnomish.app.port.tracker.HumanReply;
import com.github.oinsio.gnomish.app.port.tracker.TaskRef;
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch;
import com.github.oinsio.gnomish.githubapi.GithubHttpClient;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Implements {@code Tracker.collectDecisions} and {@code
 * Tracker.acknowledgeDecision} for the GitHub adapter (design D9, D13;
 * tracker-port spec "Decision collection anchored to the last ack"):
 * {@code collectDecisions} returns the plain comments posted after the first {@code park} marker that
 * follows the latest {@code ack} marker, or after the thread's first {@code park} marker when it holds no
 * ack, in posting order; {@code acknowledgeDecision} posts an {@code ack} marker naming the decision
 * text, which closes that stretch of the thread.
 *
 * <p>A comment before that park answers no question, since the factory had asked none (design D26 of
 * add-signal-transitions). The first park is the anchor and not the last one, because a reply the factory
 * did not acknowledge is followed by a second park and must still be collected. What counts is a
 * comment's place in the thread, never its time: a re-driven park or ack updates its own comment in place
 * and so keeps the place of the first write ({@link GithubMarkerWriter}).
 *
 * <p>A marker is whatever {@link GithubMarker#parse} reads as one, for a park as for an ack.
 *
 * <p>Implements FR12 of add-tracker-port; FR10, FR11 of add-signal-transitions.
 */
public final class GithubDecisions {

    private final GithubCommentThread commentThread;
    private final GithubMarkerWriter markerWriter;
    /** The time source every stamp this collaborator writes is read from (FR20 of supervise-daemon-loops-and-embed-dashboard). */
    private final InstantSource clock;

    public GithubDecisions(GithubHttpClient httpClient, GithubMarkerWriter markerWriter, InstantSource clock) {
        this.commentThread = new GithubCommentThread(httpClient);
        this.markerWriter = markerWriter;
        this.clock = clock;
    }

    /** Implements {@code Tracker.collectDecisions} for GitHub (FR12). */
    public List<HumanReply> collectDecisions(TaskRef ref) {
        GithubTaskId id = GithubTaskId.parse(ref.id());
        List<HumanReply> replies = new ArrayList<>();
        boolean parkedSinceAck = false;
        for (GithubCommentThread.RawComment comment : commentThread.fetchAll(id.owner(), id.repo(), id.issueNumber())) {
            Optional<ParsedMarker> marker = GithubMarker.parse(comment.body());
            if (marker.isEmpty()) {
                if (parkedSinceAck) {
                    replies.add(new HumanReply(comment.body(), comment.createdAt()));
                }
            } else if (marker.get().kind() == GithubMarkerKind.ACK) {
                replies.clear();
                parkedSinceAck = false;
            } else if (marker.get().kind() == GithubMarkerKind.PARK) {
                parkedSinceAck = true;
            }
        }
        return List.copyOf(replies);
    }

    /**
     * Implements {@code Tracker.acknowledgeDecision} for GitHub (FR12, UX3), through the shared
     * marker writer (FR11).
     *
     * <p>The ack is scoped by the tenure <em>and</em> the decision it answers, not by the tenure
     * alone: the ack is the boundary {@link #collectDecisions} starts from, and a
     * tenure can answer more than one decision. Re-driving the same ack after a crash updates its
     * own comment (UX3); acknowledging a second decision posts a new one, so the boundary lands
     * where that acknowledgment actually happened and no answered decision is collected twice.
     */
    public void acknowledgeDecision(TaskRef ref, String decisionText) {
        GithubTaskId id = GithubTaskId.parse(ref.id());
        ClaimEpoch tenure = markerWriter.tenureOf(id).orElse(null);
        String scope = (tenure == null ? "none" : Long.toString(tenure.token())) + "."
                + Integer.toHexString(decisionText.hashCode());
        markerWriter.write(
                id,
                new GithubMarkerWrite(
                        GithubMarkerKind.ACK,
                        scope,
                        "🤖 gnomish: acting on decision: " + decisionText,
                        null,
                        tenure,
                        markerWriter.instanceId(),
                        clock.instant(),
                        null));
    }
}
