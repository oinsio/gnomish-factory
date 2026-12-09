package com.github.oinsio.gnomish.adapter.tracker.github;

import com.github.oinsio.gnomish.githubapi.GithubConditionalRequestCache;
import com.github.oinsio.gnomish.githubapi.GithubHttpClient;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * The one owner of the GitHub adapter's issue-level calls (FR16 of add-subscription-limit-gate):
 * create an issue wearing a label, rewrite an issue's title and body, close an issue, and list the
 * open issues wearing a label. The condition tasks of this change are its first consumer; the
 * subtask creation of {@code add-tracker-task-hierarchy}, if it lands, takes its create from here
 * rather than writing a second one. It names no condition and no label of its own: the caller
 * hands it the label, so the configured name stays the caller's.
 *
 * <p>Status handling follows the adapter's precedent. A write's non-2xx answer is a {@link
 * GithubStateWriteException} — a {@code TrackerUnavailableException}, since the shared HTTP core
 * has already spent its retry budget on what it can retry ({@link GithubLabelOps}, {@link
 * GithubCommentUpsert}) — except a rewrite's or a close's {@code 404} and {@code 410}, which are
 * {@link GithubIssueWrite#NO_SUCH_ISSUE}: an answer about the issue, not a failure of the write
 * (design D16). A listing's non-2xx answer is a {@link GithubFeedQueryException}, as every other
 * feed read's is ({@link GithubOpenQuery}). An exhausted transport ({@code GithubHttpException})
 * leaves unchanged; the tracker translates it at its own surface, as it does for every write
 * ({@link GithubTransport}).
 *
 * <p>The listing goes through the shared {@link GithubConditionalRequestCache}, one cache key per
 * label, so an unchanged listing polled once per feed cycle is a free {@code 304} (NFR-P1).
 *
 * <p>Implements FR16, NFR-P1 of add-subscription-limit-gate.
 */
public final class GithubIssues {

    private final GithubConditionalRequestCache cache;
    private final GithubHttpClient httpClient;
    private final GithubRepoRef repo;

    /**
     * @param cache the shared conditional-request cache, whose client also carries the writes
     * @param repo the configured repository
     */
    public GithubIssues(GithubConditionalRequestCache cache, GithubRepoRef repo) {
        this.cache = cache;
        this.httpClient = cache.httpClient();
        this.repo = repo;
    }

    /** The configured repository this owner writes to. */
    public GithubRepoRef repo() {
        return repo;
    }

    /**
     * The canonical id of issue {@code number} of the configured repository, minted as every task
     * reference of this adapter is: by the client's API URL, the owner and the repository.
     */
    public GithubTaskId idOf(int number) {
        return GithubTaskId.build(httpClient.apiUrl(), repo.owner(), repo.repo(), number);
    }

    /**
     * Creates an open issue carrying {@code text} and wearing {@code label}.
     *
     * @return the new issue's number
     * @throws GithubStateWriteException if GitHub answers anything but 2xx, or an answer with no
     *     issue number
     */
    public int create(GithubIssueText text, String label) {
        HttpRequest.Builder request = json(issuesPath()).POST(body(GithubIssueJson.create(text, label)));
        HttpResponse<String> response = httpClient.send(request);
        requireSuccess(response, "create an issue in");
        try {
            return GithubIssueJson.number(response.body());
        } catch (GithubFeedQueryException e) {
            throw new GithubStateWriteException("Created an issue in %s/%s, but its answer is unreadable: %s"
                    .formatted(repo.owner(), repo.repo(), e.getMessage()));
        }
    }

    /**
     * Replaces the title and body of issue {@code number}, leaving its state as it is.
     *
     * @return the issue's state from the rewrite's own answer, or that no such issue exists
     * @throws GithubStateWriteException if GitHub answers anything else but 2xx, or an answer with
     *     no known state
     */
    public GithubIssueWrite rewrite(int number, GithubIssueText text) {
        return patch(number, GithubIssueJson.rewrite(text), "rewrite");
    }

    /**
     * Closes issue {@code number}; closing a closed issue answers {@link GithubIssueWrite#CLOSED}.
     *
     * @return the issue's state from the close's own answer, or that no such issue exists
     * @throws GithubStateWriteException if GitHub answers anything else but 2xx, or an answer with
     *     no known state
     */
    public GithubIssueWrite close(int number) {
        return patch(number, GithubIssueJson.close(), "close");
    }

    /**
     * Lists the open issues wearing {@code label}, oldest first, pull requests left out.
     *
     * @throws GithubFeedQueryException if GitHub answers anything but 2xx or 304, or an unreadable
     *     answer
     */
    public List<GithubIssueEntry> listOpen(String label) {
        String path = "%s?state=open&labels=%s&sort=created&direction=asc&per_page=100"
                .formatted(issuesPath(), URLEncoder.encode(label, StandardCharsets.UTF_8));
        String cacheKey = "open-issues:%s/%s:%s".formatted(repo.owner(), repo.repo(), label);
        String answer =
                switch (cache.get(httpClient.newRequest(path), cacheKey)) {
                    case GithubConditionalRequestCache.NotModified notModified -> notModified.previousBody();
                    case GithubConditionalRequestCache.Fresh fresh -> {
                        if (fresh.statusCode() / 100 != 2) {
                            throw new GithubFeedQueryException("Failed to list open %s issues of %s/%s: HTTP %d"
                                    .formatted(label, repo.owner(), repo.repo(), fresh.statusCode()));
                        }
                        yield fresh.body();
                    }
                };
        return GithubIssueJson.entries(answer);
    }

    private GithubIssueWrite patch(int number, String patchBody, String verb) {
        String path = "%s/%d".formatted(issuesPath(), number);
        HttpResponse<String> response = httpClient.send(json(path).method("PATCH", body(patchBody)));
        if (response.statusCode() == 404 || response.statusCode() == 410) {
            return GithubIssueWrite.NO_SUCH_ISSUE;
        }
        requireSuccess(response, verb + " issue #" + number + " of");
        try {
            return GithubIssueJson.state(response.body());
        } catch (GithubFeedQueryException e) {
            throw new GithubStateWriteException("Failed to read the state of %s/%s#%d after its %s: %s"
                    .formatted(repo.owner(), repo.repo(), number, verb, e.getMessage()));
        }
    }

    private void requireSuccess(HttpResponse<String> response, String what) {
        if (response.statusCode() / 100 != 2) {
            throw new GithubStateWriteException(
                    "Failed to %s %s/%s: HTTP %d".formatted(what, repo.owner(), repo.repo(), response.statusCode()));
        }
    }

    private HttpRequest.Builder json(String path) {
        return httpClient.newRequest(path).header("Content-Type", "application/json");
    }

    private static HttpRequest.BodyPublisher body(String json) {
        return HttpRequest.BodyPublishers.ofString(json);
    }

    private String issuesPath() {
        return "/repos/%s/%s/issues".formatted(repo.owner(), repo.repo());
    }
}
