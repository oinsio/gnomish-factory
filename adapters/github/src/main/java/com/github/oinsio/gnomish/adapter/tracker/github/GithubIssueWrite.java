package com.github.oinsio.gnomish.adapter.tracker.github;

/**
 * What an issue-level write learned of its issue from its own response (FR16; design D16 of
 * add-subscription-limit-gate): the state GitHub reports after the write, or that no such issue
 * exists. Its caller decides from it without a second read — a read before the write leaves the
 * same window a human's close can fall into, so the answer of the write itself is the one that
 * counts.
 *
 * <p>Implements FR16 of add-subscription-limit-gate.
 */
public enum GithubIssueWrite {
    /** The write landed, and the issue is open after it. */
    OPEN,
    /** The write landed, and the issue is closed after it — a rewrite does not reopen it. */
    CLOSED,
    /** GitHub answered {@code 404} or {@code 410}: the issue does not exist, or was deleted. */
    NO_SUCH_ISSUE
}
