package com.github.oinsio.gnomish.status;

import com.github.oinsio.gnomish.app.port.git.RecordedRounds;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.status.TrackerCommentFit.Part;
import com.github.oinsio.gnomish.status.TrackerCommentFit.Shortening;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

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
 * <p>The whole text is fitted to the factory's one tracker comment budget by {@link
 * TrackerCommentFit}, the one composition owner of a growing publication (design D16 of
 * add-decision-arbiter): a finish report's role and model tables leave its usage first, then its
 * stage table (design D8 of fix-untruthful-operator-reports), then the round listing collapses
 * ({@link RoundListing#fitted} is its short form), then the repeat of the last decision keeps its
 * head line, then the decision list keeps its newest records, then its newest text is cut; the head
 * lines (the visit, the transition counts and the pending signal of a gate among them), the usage's
 * totals lines, the trailer and a park's delivery note are never shortened here.
 * The text is rendered on the {@link ReportPlane#COMMENT} plane: the factory's prose is published as
 * it stands, and the untrusted fields it quotes take the comment exit's inline shape inside it.
 *
 * <p>The finish report ({@link #renderFinish}) carries the task's usage in place of the head's
 * totals line: the parts of {@link UsageMarkdownRenderer}, the one renderer of
 * {@code gnomish usage --markdown}, so the comment and the command show one text (design D8 of
 * fix-untruthful-operator-reports).
 *
 * <p>The checkpoint report ({@link #render}) carries no usage at all (FR11).
 *
 * <p>Implements FR10, FR11, UX3, NFR-R1, NFR-S1 of fix-untruthful-operator-reports; FR24, UX2 of harden-verification-integrity; FR8, NFR-R3, D16 of add-decision-arbiter; FR18, D11, D12 of add-tracker-port.
 */
public final class TrackerReport {

    private static final ReportPlane PLANE = ReportPlane.COMMENT;

    private static final StatusTextRenderer RENDERER = new StatusTextRenderer(PLANE);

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
     * @param state the task's state at the report; its own round list is never shown; never null
     * @param law the reading of the task's law the head's limits are shown from; never null
     * @param rounds the rounds the task branch records, as the store read them; never null
     * @return the report; never null
     */
    public static TrackerReport of(TaskContext context, TaskState state, StatusLawReading law, RecordedRounds rounds) {
        return new TrackerReport(StatusReport.withoutRounds(context, state, law), rounds);
    }

    /**
     * The checkpoint report's text, with {@code trailer} after the round listing: the head block
     * without its totals line and no usage block, since only the finish report carries usage (FR11,
     * design D8 of fix-untruthful-operator-reports).
     *
     * @param trailer the caller's closing lines — the branch line, a checkpoint's return path; never null
     * @return the text to post; never null
     */
    public String render(String trailer) {
        return render(trailer, "");
    }

    /**
     * The checkpoint report's text, with {@code trailer} after the round listing and a park's
     * delivery note after the trailer, fitted together ({@link TrackerCommentFit#fitted(List,
     * String)}). It carries no usage (FR11): neither the head's totals line nor the finish report's
     * usage block.
     *
     * @param trailer the caller's closing lines — the branch line, a checkpoint's return path; never null
     * @param note the park's delivery note, or an empty string; never null
     * @return the text to post; never null
     */
    public String render(String trailer, String note) {
        // The head's closing is its totals line alone (StatusReport.withoutRounds carries no
        // escalation), and a checkpoint states no usage (FR11).
        return TrackerCommentFit.fitted(parts(List.of(), trailer), note);
    }

    /**
     * The finish report's text (FR10, UX3, design D8 of fix-untruthful-operator-reports): the head
     * block without its totals line, then the task's usage as {@code gnomish usage --markdown}
     * renders it from the recorded rounds and the task's totals, then the round listing and {@code
     * trailer}. The elapsed time ends at the last recorded round's end, so a finish recovered by a
     * later pickup states the same usage (NFR-R1); a history that could not be read, or whose rounds
     * fold to other totals than the task records, is said in one line under the usage heading.
     *
     * @param trailer the caller's closing lines — the branch line; never null
     * @return the text to post; never null
     */
    public String renderFinish(String trailer) {
        // The head's closing is its totals line alone: a tracker report's head carries no escalation
        // (StatusReport.withoutRounds), and the usage block states the totals.
        return TrackerCommentFit.fitted(parts(usage(), trailer));
    }

    private List<Part> parts(List<Part> usage, String trailer) {
        List<Part> parts = new ArrayList<>(List.of(
                Part.fixed(RENDERER.opening(head)),
                TrackerCommentFit.decisionList(head.decisions(), PLANE, ""),
                Part.collapsing(
                        Shortening.LAST_DECISION,
                        RENDERER.lastDecision(head, true),
                        RENDERER.lastDecision(head, false))));
        parts.addAll(usage);
        parts.add(Part.shortening(Set.of(Shortening.ROUNDS), (step, budget) -> listing(budget)));
        parts.add(Part.fixed(trailer));
        return parts;
    }

    /**
     * The usage block: each part of the usage renderer's text after a blank line, a blank line
     * before the listing. The stage names and model ids in it already left through the comment
     * plane's inline exit, in {@link UsageMarkdownCells} (NFR-S1).
     */
    private List<Part> usage() {
        Optional<UntrustedText> unavailable = rounds.unavailableReason();
        if (unavailable.isPresent()) {
            return unavailableUsage(PLANE.render(unavailable.get()));
        }
        // The one check of the rounds against the recorded totals (design D11, row RecordedUsage):
        // gnomish usage refuses to render a disagreeing record; the finish names it instead, and still posts.
        return switch (RecordedUsage.of(rounds.rounds(), head.totals())) {
            case RecordedUsage.Agreed agreed -> usageParts(new UsageMarkdownRenderer().renderRecorded(agreed));
            case RecordedUsage.Disagreeing ignored ->
                unavailableUsage(
                        "the recorded rounds fold to other totals than the task records; `gnomish usage` names both");
        };
    }

    private static List<Part> usageParts(UsageMarkdown usage) {
        List<Part> parts = new ArrayList<>();
        parts.add(Part.fixed(block(usage.heading() + "\n\n" + usage.totals())));
        if (!usage.stages().isEmpty() || !usage.breakdown().isEmpty()) {
            parts.add(tables(usage));
        }
        parts.add(Part.fixed(block(usage.source())));
        parts.add(Part.fixed("\n"));
        return parts;
    }

    /**
     * The usage's tables as one part of the drop order (FR12, design D8): whole while the budget
     * holds them; at {@link Shortening#USAGE_BREAKDOWN} the role and model tables give way to a line
     * naming {@code gnomish usage}, and at {@link Shortening#USAGE_STAGES} the stage table goes with
     * them — both before any round of the listing is shortened.
     */
    private static Part tables(UsageMarkdown usage) {
        String whole = block(usage.stages()) + block(usage.breakdown());
        String stagesOnly = block(usage.stages()) + block(leftOut("role and model tables"));
        String none = block(leftOut("stage, role and model tables"));
        return Part.collapsing(
                List.of(Shortening.USAGE_BREAKDOWN, Shortening.USAGE_STAGES), List.of(whole, stagesOnly, none));
    }

    private static String leftOut(String tables) {
        return "(the " + tables + " are left out to fit the comment; `gnomish usage` prints the full usage)";
    }

    private static String block(String part) {
        return part.isEmpty() ? "" : "\n" + part + "\n";
    }

    private static List<Part> unavailableUsage(String why) {
        return List.of(Part.fixed("\n" + UsageMarkdownRenderer.HEADING + "\n\nUsage unavailable — " + why + "\n\n"));
    }

    private String listing(int budget) {
        return rounds.unavailableReason()
                .map(reason -> RoundListing.HEADING + " unavailable — " + PLANE.render(reason) + "\n")
                .orElseGet(() -> new RoundListing(rounds.rounds(), PLANE).fitted(budget));
    }
}
