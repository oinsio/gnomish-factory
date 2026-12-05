package com.github.oinsio.gnomish.status;

import com.github.oinsio.gnomish.domain.engine.AttemptRecord;
import java.util.List;
import java.util.Objects;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;

/**
 * The round listing of a tracker report (FR24, UX2 of harden-verification-integrity): every
 * recorded round, oldest first, under the stage its record names ({@link AttemptRecord#stage()}),
 * each with its summary line and the lines that hang under it today — check lines, advisory notes
 * and run URLs included, and egress denials ({@link StatusLineFormatter#roundDetailLines}).
 *
 * <p>The listing is fitted to a budget: a full history is as long as the task, and a comment over
 * the tracker's limit is refused on every retry. Over the budget the oldest rounds keep their
 * summary line only, one round at a time from the oldest, and one line gives the count and names
 * {@code gnomish usage}, which lists every round. Should even the summary lines not fit, the oldest
 * are omitted the same way and counted on that line — the report must still post.
 *
 * <p>Implements FR24, UX2 of harden-verification-integrity.
 */
final class RoundListing {

    /** The listing's heading, which also opens the line of an unavailable history. */
    static final String HEADING = "Rounds:";

    private final List<Round> rounds;
    private final ReportPlane plane;

    /**
     * @param records the recorded rounds, oldest first
     * @param plane the plane the listing is bound for
     */
    RoundListing(List<AttemptRecord> records, ReportPlane plane) {
        var renderer = new StatusTextRenderer(plane);
        this.rounds = records.stream()
                .map(record -> new Round(
                        record.stage(),
                        renderer.renderAttemptSummary(record),
                        StatusLineFormatter.roundDetailLines(record, plane)))
                .toList();
        this.plane = plane;
    }

    /**
     * The listing in at most {@code budget} characters when any shortening reaches it: in full when
     * it fits, else with the fewest oldest rounds shortened to their summary line, else with the
     * fewest oldest rounds omitted.
     *
     * @param budget the characters the listing may fill
     * @return the listing, every line ending in a newline
     */
    String fitted(int budget) {
        if (rounds.isEmpty()) {
            return HEADING + " none recorded\n";
        }
        // One step at a time: the oldest rounds shortened one by one, then omitted one by one — a
        //     bounded, lazy sequence, so the first listing that fits is the only one rendered past it.
        int count = rounds.size();
        return IntStream.rangeClosed(0, 2 * count)
                .mapToObj(step -> render(Math.min(step, count), Math.max(0, step - count)))
                .filter(listing -> listing.length() <= budget)
                .findFirst()
                .orElseGet(() -> render(count, count));
    }

    /** The listing with its {@code shortened} oldest rounds summary-only, of which the {@code omitted} oldest are left out. */
    private String render(int shortened, int omitted) {
        StringBuilder out = new StringBuilder(HEADING).append('\n');
        if (shortened > 0) {
            out.append("  ").append(notice(shortened - omitted, omitted)).append('\n');
        }
        @Nullable String stage = null;
        for (int index = omitted; index < rounds.size(); index++) {
            Round round = rounds.get(index);
            if (!Objects.equals(round.stage(), stage)) {
                stage = round.stage();
                out.append("  Stage ").append(plane.line(stage)).append(":\n");
            }
            out.append("    ").append(round.summary()).append('\n');
            if (index >= shortened) {
                round.details()
                        .forEach(detail -> out.append("      ").append(detail).append('\n'));
            }
        }
        return out.toString();
    }

    /** The one line that says the listing was shortened, how far, and where the full history is. */
    static String notice(int summaryOnly, int omitted) {
        String dropped = omitted == 0 ? "" : " and " + omitted + " omitted";
        return "(" + summaryOnly + " earlier rounds listed by their summary line only" + dropped
                + "; `gnomish usage` lists every round in full)";
    }

    /** One round as the listing renders it: its stage, its summary line, the lines under it. */
    private record Round(String stage, String summary, List<String> details) {}
}
