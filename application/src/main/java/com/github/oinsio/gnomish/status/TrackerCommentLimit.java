package com.github.oinsio.gnomish.status;

/**
 * The one statement of how long a comment the factory may post to a tracker: the tightest comment
 * limit among the supported and planned trackers, and the body budget derived from it. The budget
 * is read by three owners and no one else (design D16 of add-decision-arbiter, pinned by an
 * architecture spec): the fit of a growing publication ({@link TrackerCommentFit} — the finish and
 * checkpoint report, the escalation park), the tracker port's backstop ({@code
 * CommentBudgetTracker}, which cuts any text still over it head and tail), and the abort report's
 * cause ({@code AbortCauseBudget}, design D1-D4 of cap-abort-cause-length) — so none can drift
 * apart when a tracker with a tighter limit arrives.
 *
 * <p>A tracker refuses a comment over its limit on every retry, so a text over it would stall the
 * write for good; the budget keeps headroom under the limit for the framing a report adds around
 * the bounded text. Not configurable: it guards a hard API limit, not a preference.
 *
 * <p>Implements FR1 of cap-abort-cause-length; FR24 of harden-verification-integrity; NFR-R3, D16
 * of add-decision-arbiter.
 */
public final class TrackerCommentLimit {

    /**
     * The tightest comment limit among the supported and planned trackers: Jira Cloud's 32,767
     * characters (GitHub's is 65,536).
     */
    public static final int TIGHTEST_LIMIT_CHARS = 32_767;

    /**
     * The characters a bounded text may fill: the limit less headroom for the framing around it —
     * counts, timestamps and guidance, well under 1,000 characters today.
     */
    public static final int BUDGET_CHARS = TIGHTEST_LIMIT_CHARS - 4_767;

    private TrackerCommentLimit() {}
}
