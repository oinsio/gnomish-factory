package com.github.oinsio.gnomish.status;

import com.github.oinsio.gnomish.domain.engine.AttemptRecord;
import com.github.oinsio.gnomish.domain.engine.CheckResult;
import com.github.oinsio.gnomish.domain.engine.ExecutorRole;
import com.github.oinsio.gnomish.domain.engine.ParticipantUsage;
import com.github.oinsio.gnomish.domain.engine.UsageFold;
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Renders a task's usage as Markdown (FR20, design D16 of define-executor-contract; design D8 of
 * fix-untruthful-operator-reports): the report {@code gnomish usage --markdown} prints and the
 * usage-report stage posts verbatim, and the parts the finish report carries. It names the time
 * elapsed since the first round, the agent and checks time, the rounds, tokens and cost, a
 * per-stage table (rounds, agent time, checks time, tokens, cost), and a per-role and a per-model
 * table in one collapsed block, the cost printed as a lower bound whenever the snapshot says it is
 * incomplete. The figures are the compact ones of {@link UsageMarkdownCells} (UX4).
 *
 * <p>The elapsed time ends at an instant the caller chooses: the command passes its clock ({@link
 * #render}), the finish report the end of the last recorded round ({@link #renderRecorded}, NFR-R1).
 *
 * <p>Every token and cost figure comes from the one {@link UsageFold}: a stage's figures are the
 * fold of that stage's rounds, the role and model tables and the total row read the totals of the
 * {@link RecordedUsage.Agreed} the caller passes — the one owner of the check of the rounds against
 * the recorded totals, so the source line's "checked" is never printed unchecked (design D11, row
 * {@code RecordedUsage}). This class adds no token and no cost; the times it adds are the agent's wall times
 * and the check durations, which the snapshot does not carry. The roles are shown by their record
 * names with the render labels beside them ("gnome", "judge", "arbiter"), which are never record
 * vocabulary.
 *
 * <p>Implements FR20, G5 of define-executor-contract; FR10, UX3, UX4 of
 * fix-untruthful-operator-reports.
 */
public final class UsageMarkdownRenderer {

    /** The report's heading, which the usage-report stage's check looks for on the pull request. */
    public static final String HEADING = "## Factory usage";

    private static final String KIND_COLUMNS = " | Input | Output | Cache write | Cache read | Total |";
    private static final String KIND_RULE = "|------:|-------:|------------:|-----------:|------:|";

    /**
     * Renders {@code usage}'s rounds as the report's parts.
     *
     * @param usage the recorded rounds with the totals they fold to, as {@link RecordedUsage#of} checked them
     * @param elapsedEnd the instant the elapsed time runs to
     * @return the parts; never null
     */
    public UsageMarkdown render(RecordedUsage.Agreed usage, Instant elapsedEnd) {
        List<AttemptRecord> rounds = usage.rounds();
        UsageSnapshot totals = usage.totals();
        if (rounds.isEmpty()) {
            return new UsageMarkdown(HEADING, "No rounds are recorded on the task branch.", "", "", "");
        }
        return new UsageMarkdown(
                HEADING,
                totals(rounds, totals, elapsedEnd),
                stages(rounds, totals),
                breakdown(totals),
                "Source: " + totals.rounds()
                        + " rounds recorded on the task branch, folded once and checked against its recorded totals.");
    }

    /**
     * Renders {@code usage}'s rounds as the report's parts, the elapsed time ending where the last
     * round ends: its start plus its agent time and its checks time, the same durations the totals
     * lines name. The text depends on the record only, so a report rebuilt by a later pickup states
     * the same times (NFR-R1).
     *
     * @param usage the recorded rounds with the totals they fold to, as {@link RecordedUsage#of} checked them
     * @return the parts; never null
     */
    public UsageMarkdown renderRecorded(RecordedUsage.Agreed usage) {
        List<AttemptRecord> rounds = usage.rounds();
        if (rounds.isEmpty()) {
            return render(usage, Instant.EPOCH);
        }
        List<AttemptRecord> last = List.of(rounds.getLast());
        Instant end = rounds.getLast().startedAt().plus(agentTime(last)).plus(checksTime(last));
        return render(usage, end);
    }

    /** The two lines of UX3, a blank line between them so Markdown keeps them apart. */
    private static String totals(List<AttemptRecord> rounds, UsageSnapshot totals, Instant elapsedEnd) {
        return "Elapsed from the first round: "
                + UsageMarkdownCells.duration(elapsed(rounds, elapsedEnd))
                + ", time parked for a human included; agent time "
                + UsageMarkdownCells.duration(agentTime(rounds))
                + ", checks time "
                + UsageMarkdownCells.duration(checksTime(rounds))
                + ".\n\nRounds " + totals.rounds()
                + ", tokens " + UsageMarkdownCells.count(UsageFold.total(totals))
                + ", cost " + UsageMarkdownCells.cost(totals.cost())
                + ".";
    }

    private static String stages(List<AttemptRecord> rounds, UsageSnapshot totals) {
        List<String> out = new ArrayList<>(List.of("### Time, tokens and cost per stage", ""));
        out.add("| Stage | Rounds | Agent time | Checks time | Tokens | Cost |");
        out.add("|-------|-------:|-----------:|------------:|-------:|-----:|");
        byStage(rounds).forEach((stage, stageRounds) -> out.add(stageLine(stage, stageRounds)));
        out.add("| **Total** | " + totals.rounds() + " | " + UsageMarkdownCells.duration(agentTime(rounds)) + " | "
                + UsageMarkdownCells.duration(checksTime(rounds)) + " | "
                + UsageMarkdownCells.count(UsageFold.total(totals)) + " | "
                + UsageMarkdownCells.cost(totals.cost()) + " |");
        return String.join("\n", out);
    }

    /** The role and model tables in one block a reader opens on demand. */
    private static String breakdown(UsageSnapshot totals) {
        List<String> out = new ArrayList<>(List.of(
                "<details>", "<summary>Tokens per role and per model</summary>", "", "### Tokens per role", ""));
        out.add("| Role" + KIND_COLUMNS);
        out.add("|------" + KIND_RULE);
        for (ExecutorRole role : ExecutorRole.values()) {
            if (totals.byRole().containsKey(role)) {
                out.add("| " + roleLabel(role) + " | " + UsageMarkdownCells.kinds(UsageFold.roleTotal(totals, role))
                        + " |");
            }
        }
        out.addAll(List.of("", "### Tokens per model", ""));
        out.add("| Model" + KIND_COLUMNS);
        out.add("|-------" + KIND_RULE);
        new TreeMap<>(UsageFold.byModel(totals))
                .forEach((model, tokens) -> out.add(
                        "| " + UsageMarkdownCells.name(model) + " | " + UsageMarkdownCells.kinds(tokens) + " |"));
        out.addAll(List.of("", "</details>"));
        return String.join("\n", out);
    }

    private static String stageLine(String stage, List<AttemptRecord> stageRounds) {
        UsageSnapshot folded = UsageFold.foldAll(stageRounds);
        return "| " + UsageMarkdownCells.name(stage) + " | " + folded.rounds() + " | "
                + UsageMarkdownCells.duration(agentTime(stageRounds)) + " | "
                + UsageMarkdownCells.duration(checksTime(stageRounds)) + " | "
                + UsageMarkdownCells.count(UsageFold.total(folded)) + " | "
                + UsageMarkdownCells.cost(folded.cost()) + " |";
    }

    /** The rounds grouped by the stage their record names, stages in the order they first ran. */
    private static Map<String, List<AttemptRecord>> byStage(List<AttemptRecord> rounds) {
        Map<String, List<AttemptRecord>> byStage = new LinkedHashMap<>();
        for (AttemptRecord round : rounds) {
            byStage.computeIfAbsent(round.stage(), ignored -> new ArrayList<>()).add(round);
        }
        return byStage;
    }

    /** From the first round's start to {@code end}; zero when a clock ahead of the end's wrote it. */
    private static Duration elapsed(List<AttemptRecord> rounds, Instant end) {
        Duration elapsed = Duration.between(rounds.getFirst().startedAt(), end);
        return elapsed.isNegative() ? Duration.ZERO : elapsed;
    }

    /** The executors' wall times: every {@code transform} entry that knows its own. */
    private static Duration agentTime(List<AttemptRecord> rounds) {
        Duration time = Duration.ZERO;
        for (AttemptRecord round : rounds) {
            for (ParticipantUsage entry : round.usage()) {
                Duration wall = entry.wallTime();
                if (entry.role() == ExecutorRole.TRANSFORM && wall != null) {
                    time = time.plus(wall);
                }
            }
        }
        return time;
    }

    /** The verification checks' durations, judges included. */
    private static Duration checksTime(List<AttemptRecord> rounds) {
        Duration time = Duration.ZERO;
        for (AttemptRecord round : rounds) {
            for (CheckResult check : round.checkResults()) {
                time = time.plus(check.duration());
            }
        }
        return time;
    }

    /** The role's record name with its render label. */
    private static String roleLabel(ExecutorRole role) {
        return switch (role) {
            case TRANSFORM -> "transform (gnome)";
            case VERDICT -> "verdict (judge)";
            case DECISION -> "decision (arbiter)";
            case EFFECT -> "effect";
        };
    }
}
