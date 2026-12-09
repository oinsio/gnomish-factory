package com.github.oinsio.gnomish.adapter.tracker.github;

import com.github.oinsio.gnomish.githubapi.GithubConditionalRequestCache;
import java.util.Optional;

/**
 * The single-issue read of this adapter: one "Get an issue" request through the shared {@link
 * GithubConditionalRequestCache}, under the {@code issue:…} key, so an unchanged issue re-read is a
 * free {@code 304} (NFR-P1 of add-tracker-port). Its two readers share the key and so the ETag:
 * {@link GithubTaskFetcher}, which builds the task's facts from the answer, and {@link
 * GithubClaimLease}, which reads the labels to refuse a condition issue before it writes anything
 * (FR15 of add-subscription-limit-gate) — a claim that follows a fetch of the same issue pays no
 * rate-limit budget for the read.
 *
 * <p>Implements FR2, NFR-P1 of add-tracker-port; FR15 of add-subscription-limit-gate.
 *
 * @param cache the shared conditional-request cache
 */
record GithubIssueReader(GithubConditionalRequestCache cache) {

    /**
     * The issue {@code id} names, or empty when GitHub answers {@code 404}.
     *
     * @throws GithubFeedQueryException when GitHub answers any other non-2xx status
     */
    Optional<GithubIssueDetail> read(GithubTaskId id) {
        String path = "/repos/%s/%s/issues/%d".formatted(id.owner(), id.repo(), id.issueNumber());
        String cacheKey = "issue:%s/%s#%d".formatted(id.owner(), id.repo(), id.issueNumber());
        return switch (cache.get(cache.httpClient().newRequest(path), cacheKey)) {
            case GithubConditionalRequestCache.NotModified notModified ->
                Optional.of(GithubIssueDetailParser.parse(notModified.previousBody()));
            case GithubConditionalRequestCache.Fresh fresh -> {
                if (fresh.statusCode() == 404) {
                    yield Optional.empty();
                }
                if (fresh.statusCode() / 100 != 2) {
                    throw new GithubFeedQueryException("Failed to fetch issue %s/%s#%d: HTTP %d"
                            .formatted(id.owner(), id.repo(), id.issueNumber(), fresh.statusCode()));
                }
                yield Optional.of(GithubIssueDetailParser.parse(fresh.body()));
            }
        };
    }
}
