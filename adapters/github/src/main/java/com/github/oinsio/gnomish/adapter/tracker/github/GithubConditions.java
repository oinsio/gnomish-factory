package com.github.oinsio.gnomish.adapter.tracker.github;

import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord;
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef;
import com.github.oinsio.gnomish.app.port.tracker.ConditionTask;
import com.github.oinsio.gnomish.app.port.tracker.ConditionText;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The GitHub adapter's condition tasks (FR5, FR16, UX1, UX2 of add-subscription-limit-gate): a
 * condition task is an open issue wearing the configured condition label, whose title is the
 * caller's {@link ConditionText#title()} and whose body is the record line {@link
 * GithubConditionRecord} renders followed by the caller's text. Closing the issue closes the
 * condition; a called human is the needs-human label on it. The reference of a condition task is
 * the issue's canonical id, minted as a task reference is ({@link GithubTaskId}), so a reader that
 * must name the issue as a task maps one to the other by the id alone.
 *
 * <p>Issue-level calls go through {@link GithubIssues}, the label write through {@link
 * GithubLabelOps}; this class holds the mapping between them and the port's condition values.
 * The listing is one request for the label, whatever the number of tasks (NFR-P1).
 *
 * <p>Implements FR5, FR16, NFR-P1, NFR-S1 of add-subscription-limit-gate.
 */
public final class GithubConditions {

    private final GithubIssues issues;
    private final GithubLabelOps labelOps;
    private final GithubStateLabels stateLabels;

    /**
     * @param issues the issue-level owner of the configured repository
     * @param labelOps the label writer, for the needs-human label
     * @param stateLabels the configured labels, of which the condition label names a condition issue
     *     and the needs-human one is read and written
     */
    public GithubConditions(GithubIssues issues, GithubLabelOps labelOps, GithubStateLabels stateLabels) {
        this.issues = issues;
        this.labelOps = labelOps;
        this.stateLabels = stateLabels;
    }

    /** Every open issue wearing the condition label, with its record as read and its needs-human fact. */
    public List<ConditionTask> list() {
        return issues.listOpen(stateLabels.condition()).stream()
                .map(entry -> new ConditionTask(
                        refOf(entry.number()),
                        GithubConditionRecord.read(entry.body()),
                        entry.labels().contains(stateLabels.needsHuman())))
                .toList();
    }

    /**
     * Creates a condition issue when {@code open} is null or names no issue of the configured
     * repository, or rewrites the title and body of the issue {@code open} names and returns {@code
     * open} when the rewrite's own answer reports the issue open (design D16). When that answer
     * reports the issue closed, or no such issue, a new issue is created in the same call and its
     * reference returned: the closed one is not reopened, and its rewritten text is read by no one,
     * since no listing reports a closed issue. No read precedes the rewrite — a read before the
     * write leaves the same window a human's close can fall into.
     */
    public ConditionRef record(@Nullable ConditionRef open, ConditionRecord record, ConditionText text) {
        var issueText = new GithubIssueText(text.title(), GithubConditionRecord.render(record, text.text()));
        if (open != null) {
            Integer number = ownNumberOf(open);
            if (number != null && issues.rewrite(number, issueText) == GithubIssueWrite.OPEN) {
                return open;
            }
        }
        return refOf(issues.create(issueText, stateLabels.condition()));
    }

    /**
     * Closes the condition issue; a closed or deleted one is left as it is.
     *
     * @throws GithubStateWriteException when GitHub reports the issue open after the close
     */
    public void close(ConditionRef ref) {
        if (issues.close(numberOf(ref)) == GithubIssueWrite.OPEN) {
            throw new GithubStateWriteException(
                    "GitHub reported the condition issue %s open after closing it".formatted(ref.id()));
        }
    }

    /** Puts the needs-human label on the condition issue; adding a label never reopens an issue. */
    public void callHuman(ConditionRef ref) {
        GithubRepoRef repo = issues.repo();
        labelOps.addLabel(repo.owner(), repo.repo(), numberOf(ref), stateLabels.needsHuman());
    }

    private ConditionRef refOf(int number) {
        return new ConditionRef(issues.idOf(number).canonicalId());
    }

    private static int numberOf(ConditionRef ref) {
        return GithubTaskId.parse(ref.id()).issueNumber();
    }

    /**
     * The issue number {@code ref} names when it is the canonical id of an issue of the configured
     * repository, or null for a reference this tracker does not know — one it cannot parse, or one
     * naming another host or repository, whose number is not an issue of this repository and must
     * never be rewritten as one.
     */
    private @Nullable Integer ownNumberOf(ConditionRef ref) {
        GithubTaskId id;
        try {
            id = GithubTaskId.parse(ref.id());
        } catch (IllegalArgumentException e) {
            return null;
        }
        return id.equals(issues.idOf(id.issueNumber())) ? id.issueNumber() : null;
    }
}
