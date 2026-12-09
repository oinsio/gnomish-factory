package com.github.oinsio.gnomish.adapter.tracker.github;

import com.github.oinsio.gnomish.app.port.tracker.ClaimFacts;
import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity;
import com.github.oinsio.gnomish.app.port.tracker.ReadyTask;
import com.github.oinsio.gnomish.app.port.tracker.TaskRef;
import com.github.oinsio.gnomish.githubapi.GithubConditionalRequestCache;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Implements the read side of {@code Tracker.listReady} for the GitHub
 * adapter (github-tracker spec, "Feed via List Issues with PR filtering"):
 * queries the List Issues API — never the Search API — with {@code
 * state=open}, the configured ready label, sorted ascending by creation,
 * filters out entries that are pull requests, and enriches each remaining
 * issue with {@link com.github.oinsio.gnomish.app.port.tracker.AbortFacts}
 * read from its comments (FR8 of add-tracker-port).
 *
 * <p>Both reads go through the shared {@link GithubConditionalRequestCache}
 * (constructor-injected, so the same instance is reused across repeated
 * polls): the feed request itself, and the one additional comments fetch per
 * ready issue that {@link GithubAbortFactsReader#fetchMarkers} does to enrich
 * each entry. So steady-state polling of an unchanged queue of N tasks costs
 * no rate-limit budget — the feed and each unchanged comment thread come back
 * as a {@code 304 Not Modified} reusing the cached body (NFR-P1). The
 * comments-thread ETag is keyed identically to {@code fetchTask}'s, so a claim
 * that immediately re-reads the same issue reuses this enrichment fetch's
 * cached body.
 *
 * <p>Implements FR8 of add-tracker-port; also FR7 and NFR-P1 of
 * add-factory-serve — the adapter-derived "returned" fact each entry
 * carries ({@link GithubHistoryFactReader}) and the conditional-request
 * idle polling the serve feed relies on. The "finished" fact (FR1 of
 * enforce-finish-terminality) is derived from that same reader and the same
 * per-issue comments fetch, so it costs no additional GitHub API call
 * (NFR-P1 of enforce-finish-terminality).
 *
 * <p>An entry wearing the condition label is a condition task a human put the ready label on, and
 * no task: it is dropped by the labels the listing response already carries, before its comments
 * would be read, so the exclusion costs no request (FR15, design D9 of add-subscription-limit-gate;
 * {@link GithubStateLabels#isCondition}). The held fact of each entry is read from the same
 * comments as the others ({@link GithubHeldFact}; FR9, NFR-P1 of that change).
 */
public final class GithubFeedQuery {

    private final GithubConditionalRequestCache cache;
    private final GithubAbortFactsReader abortFactsReader;
    private final String owner;
    private final String repo;
    private final GithubStateLabels labels;
    private final String apiUrl;

    /**
     * @param cache the shared conditional-request cache; reused across polls
     *     so this feed query's ETag survives between calls (NFR-P1)
     * @param owner the configured repository owner
     * @param repo the configured repository name
     * @param labels the configured label names: the ready label is the feed's filter, and the
     *     condition label drops an entry (FR15 of add-subscription-limit-gate)
     */
    public GithubFeedQuery(GithubConditionalRequestCache cache, String owner, String repo, GithubStateLabels labels) {
        this.cache = cache;
        this.abortFactsReader = new GithubAbortFactsReader(cache);
        this.owner = owner;
        this.repo = repo;
        this.labels = labels;
        this.apiUrl = cache.httpClient().apiUrl();
    }

    /**
     * Returns up to {@code limit} ready tasks in ascending-creation queue
     * order, each enriched with {@link
     * com.github.oinsio.gnomish.app.port.tracker.AbortFacts} (FR8, FR1 of
     * add-tracker-port).
     *
     * @param limit the maximum number of entries to return; must be positive
     */
    public List<ReadyTask> listReady(int limit) {
        if (limit <= 0) {
            throw new IllegalArgumentException("listReady limit must be positive, was " + limit);
        }
        String path = "/repos/%s/%s/issues?state=open&labels=%s&sort=created&direction=asc&per_page=100"
                .formatted(owner, repo, URLEncoder.encode(labels.ready(), StandardCharsets.UTF_8));
        String cacheKey = "feed:" + owner + "/" + repo;
        var result = cache.get(cache.httpClient().newRequest(path), cacheKey);
        String body =
                switch (result) {
                    // A non-2xx feed read is an outage, not an empty queue: parsing an error body
                    // as a listing would report "no ready tasks" (or fail obscurely) on every
                    // rate-limited 403 and gone repo. Same guard, same exception as listOpen's.
                    case GithubConditionalRequestCache.Fresh fresh -> {
                        if (fresh.statusCode() / 100 != 2) {
                            throw new GithubFeedQueryException("Failed to fetch ready %s issues for %s/%s: HTTP %d"
                                    .formatted(labels.ready(), owner, repo, fresh.statusCode()));
                        }
                        yield fresh.body();
                    }
                    case GithubConditionalRequestCache.NotModified notModified -> notModified.previousBody();
                };

        List<GithubIssueFeedParser.IssueRef> issues = GithubIssueFeedParser.parseIssues(body);
        List<ReadyTask> readyTasks = new ArrayList<>();
        for (GithubIssueFeedParser.IssueRef issue : issues) {
            if (readyTasks.size() >= limit) {
                break;
            }
            if (labels.isCondition(issue.labels())) {
                continue;
            }
            int issueNumber = issue.number();
            TaskRef ref = new TaskRef(
                    GithubTaskId.build(apiUrl, owner, repo, issueNumber).canonicalId());
            // FR7, NFR-P1: one comments fetch per issue, reused for every fact below — no extra
            // GitHub API read for the returned, finished, or claim facts.
            String commentsBody = abortFactsReader.fetchCommentsBody(owner, repo, issueNumber);
            List<ParsedMarker> markers = GithubCommentParser.parseMarkers(commentsBody);
            var abortFacts = GithubAbortFactsReader.foldAbortMarkers(markers);
            boolean returned = GithubHistoryFactReader.derive(markers);
            boolean finished = GithubHistoryFactReader.deriveFinished(markers);
            // FR7, NFR-P1 of add-board-command: the title rides the same list-issues response —
            // no per-task fetchTask fan-out.
            // FR19 of harden-task-branch-contract: the claim footprint rides the same fetch, so a
            // ready-labeled issue that still carries a claim marker is visible to the sweep instead
            // of losing races to a ghost.
            List<GithubClaimComment.Candidate> comments = GithubClaimComment.parse(commentsBody);
            ClaimFacts claim = GithubTrackerFacts.claim(comments);
            // FR9, NFR-P1 of add-subscription-limit-gate: the held fact rides the same comments.
            ConditionIdentity heldBy = GithubHeldFact.of(comments);
            readyTasks.add(new ReadyTask(
                    ref, abortFacts, returned, finished, UntrustedText.tracker(issue.title()), claim, heldBy));
        }
        return List.copyOf(readyTasks);
    }
}
