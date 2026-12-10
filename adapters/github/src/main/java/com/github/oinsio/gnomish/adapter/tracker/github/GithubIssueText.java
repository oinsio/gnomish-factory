package com.github.oinsio.gnomish.adapter.tracker.github;

/**
 * The text the factory writes into an issue: its title and its body (FR16 of
 * add-subscription-limit-gate). Factory-authored text on its way out, never text read back from
 * GitHub — a read issue's title and body travel as {@code UntrustedText} on {@link
 * GithubIssueEntry}.
 *
 * <p>A type of its own rather than two {@code String} parameters, which a caller could transpose.
 * It names no condition: the issue-level owner {@link GithubIssues} serves every issue the adapter
 * writes, condition tasks today and, if it lands, the subtasks of {@code add-tracker-task-hierarchy}.
 *
 * <p>Inert value data compared by content.
 *
 * <p>Implements FR16 of add-subscription-limit-gate.
 *
 * @param title the issue's title; never null
 * @param body the issue's body; never null
 */
public record GithubIssueText(String title, String body) {}
