package com.github.oinsio.gnomish.status;

import com.github.oinsio.gnomish.app.port.git.RecordedRounds;
import com.github.oinsio.gnomish.domain.engine.Position;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot;

/**
 * The text of a report a take posts to the tracker — the finish report and the checkpoint report
 * (FR24, UX2, design D5 as amended 2026-12-05, D8 row "Recorded rounds of a task" of
 * harden-verification-integrity): the task's head block ({@link StatusTextRenderer#renderFull} of a
 * round-less {@link StatusReport}), then the rounds the task branch records, stage by stage
 * ({@link RoundListing}), then the caller's trailer.
 *
 * <p>The rounds come only as {@link RecordedRounds}, which only the store's read produces: the
 * builder has no parameter for a state's round list, which the state file empties at every advance
 * and which a recovering pickup could not rebuild — so a fresh exit and a recovered one post the
 * same text. A history that could not be read is one line naming why; the report still posts.
 *
 * <p>The whole text is fitted to the factory's one tracker comment budget ({@link
 * TrackerCommentLimit#BUDGET_CHARS}): the listing gets what the head and the trailer leave of it.
 * The text is rendered on the {@link ReportPlane#COMMENT} plane: the factory's prose is published as
 * it stands, and the untrusted fields it quotes take the comment exit's inline shape inside it.
 *
 * <p>Implements FR24, UX2 of harden-verification-integrity; FR18, D11, D12 of add-tracker-port.
 */
public final class TrackerReport {

    private static final ReportPlane PLANE = ReportPlane.COMMENT;

    private final StatusReport head;
    private final RecordedRounds rounds;

    private TrackerReport(StatusReport head, RecordedRounds rounds) {
        this.head = head;
        this.rounds = rounds;
    }

    /**
     * The report of a task over the rounds its branch records.
     *
     * @param context the task's identity and decisions; never null
     * @param position the task's position at the report; never null
     * @param totals the usage snapshot of the whole task; never null
     * @param rounds the rounds the task branch records, as the store read them; never null
     * @return the report; never null
     */
    public static TrackerReport of(
            TaskContext context, Position position, UsageSnapshot totals, RecordedRounds rounds) {
        return new TrackerReport(StatusReport.withoutRounds(context, position, totals), rounds);
    }

    /**
     * The report's text, with {@code trailer} after the round listing.
     *
     * @param trailer the caller's closing lines — the branch line, a checkpoint's return path; never null
     * @return the text to post; never null
     */
    public String render(String trailer) {
        String top = new StatusTextRenderer(PLANE).renderFull(head);
        return top + listing(TrackerCommentLimit.BUDGET_CHARS - top.length() - trailer.length()) + trailer;
    }

    private String listing(int budget) {
        return rounds.unavailableReason()
                .map(reason -> RoundListing.HEADING + " unavailable — " + PLANE.render(reason) + "\n")
                .orElseGet(() -> new RoundListing(rounds.rounds(), PLANE).fitted(budget));
    }
}
