package com.github.oinsio.gnomish.adapter.tracker.github;

import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;

/**
 * One open issue of a label listing (FR16 of add-subscription-limit-gate), as {@link GithubIssues}
 * read it: its number, its title and body minted as tracker text at the read (whoever may edit an
 * issue wrote them), and the names of the labels it wears.
 *
 * <p>The label names stay plain strings, as {@link GithubIssueFeedParser.IssueRef}'s do: a reader
 * only compares them with the configured names, and no label text reaches a log or a comment
 * through this entry.
 *
 * <p>Inert value data compared by content.
 *
 * <p>Implements FR16 of add-subscription-limit-gate.
 *
 * @param number the issue number
 * @param title the issue's title; never null
 * @param body the issue's body, empty when GitHub reports none; never null
 * @param labels the names of the labels the issue wears, in wire order; never null
 */
public record GithubIssueEntry(int number, UntrustedText title, UntrustedText body, List<String> labels) {}
