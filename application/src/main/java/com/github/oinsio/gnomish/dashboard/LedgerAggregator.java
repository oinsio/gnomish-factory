package com.github.oinsio.gnomish.dashboard;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.oinsio.gnomish.serveobservability.ConditionTokens;
import com.github.oinsio.gnomish.serveobservability.LedgerTokenUsage;
import com.github.oinsio.gnomish.serveobservability.ObservabilityPaths;
import com.github.oinsio.gnomish.serveobservability.OutcomeCounts;
import com.github.oinsio.gnomish.serveobservability.TaskOutcome;
import com.github.oinsio.gnomish.serveobservability.json.LedgerLineReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Aggregates the last N daily ledger files into the dashboard's history-
 * section view model (task 1.3): per-day {@code taskOutcome} counts and
 * window-total tokens-by-model with their grand total. Other {@link
 * com.github.oinsio.gnomish.serveobservability.LedgerLine} variants ({@code
 * lifecycle}, {@code runSummary}, and the per-round {@code roundOutcome} line of
 * define-executor-contract, NFR-O2, UX3 — a stage round's and, since
 * migrate-verify-to-executor-contract (NFR-O1, UX3), an executor check's, role {@code verdict},
 * with its {@code check} index, {@code resumedKey} and, since harden-verification-integrity (FR6), its
 * {@code severity}, so an advisory check's failure is no task outcome; and the {@code sweepAction}
 * line, its {@code guardDenials} count of fix-egress-denial-channel, NFR-O3, included) are ignored: the day view sums the
 * {@code taskOutcome} snapshots only, so a round is never counted twice. Reuses {@link
 * LedgerLineReader} for the torn-last-line tolerance (NFR-R2 of
 * add-serve-observability) — a malformed non-tail line still surfaces as an
 * {@link IOException}, unweakened; a day whose ledger file does not exist
 * (outside retention, or before the instance's first run) is silently
 * skipped rather than failing the whole window (design D5). A well-formed
 * {@code taskOutcome} line whose {@code outcome} is missing or unrecognized
 * (e.g. an outcome a newer factory version introduced) is skipped too, not
 * counted and never raised — the render must survive it (FR6, NFR-R1).
 *
 * <p>Implements FR6 of add-dashboard-page (design D5). Implements FR10 of add-project-registry.
 */
public final class LedgerAggregator {

    /** Default history window (design D5): the last 7 UTC days. */
    public static final int DEFAULT_WINDOW_DAYS = 7;

    private final LedgerLineReader reader;

    /** Builds an aggregator backed by a fresh {@link LedgerLineReader} instance. */
    public LedgerAggregator() {
        this.reader = new LedgerLineReader();
    }

    /**
     * Aggregates the {@link #DEFAULT_WINDOW_DAYS}-day window ending at {@code today}.
     *
     * @param serveDir the instance's serve directory the ledger files live in; never null
     * @param today the reference UTC date the window ends at (inclusive); never null
     * @return the aggregated history view
     * @throws IOException if a ledger file within the window has a malformed non-tail line (NFR-R2)
     */
    public LedgerHistoryView aggregate(Path serveDir, LocalDate today) throws IOException {
        return aggregate(serveDir, today, DEFAULT_WINDOW_DAYS);
    }

    /**
     * Aggregates the {@code windowDays}-day window ending at {@code today}.
     *
     * @param serveDir the instance's serve directory the ledger files live in; never null
     * @param today the reference UTC date the window ends at (inclusive); never null
     * @param windowDays how many trailing days to include; must be positive
     * @return the aggregated history view, oldest day first
     * @throws IOException if a ledger file within the window has a malformed non-tail line (NFR-R2)
     */
    public LedgerHistoryView aggregate(Path serveDir, LocalDate today, int windowDays) throws IOException {
        List<DayOutcomeCounts> perDay = new ArrayList<>();
        Map<String, LedgerTokenUsage> tokensByModel = new LinkedHashMap<>();
        for (int offset = windowDays - 1; offset >= 0; offset--) {
            LocalDate date = today.minusDays(offset);
            Path file = ObservabilityPaths.ledgerFile(serveDir, date);
            if (!Files.exists(file)) {
                continue;
            }
            List<JsonNode> lines = reader.read(file);
            perDay.add(dayRow(date, lines, tokensByModel));
        }
        return new LedgerHistoryView(perDay, tokensByModel, grandTotal(tokensByModel));
    }

    /** The card's grand total, summed here so the renderer adds nothing (D10); overflow fails loudly. */
    private static long grandTotal(Map<String, LedgerTokenUsage> tokensByModel) {
        long total = 0L;
        for (LedgerTokenUsage usage : tokensByModel.values()) {
            total = Math.addExact(
                    total,
                    Math.addExact(
                            Math.addExact(usage.input(), usage.output()),
                            Math.addExact(usage.cacheCreation(), usage.cacheRead())));
        }
        return total;
    }

    private static DayOutcomeCounts dayRow(
            LocalDate date, List<JsonNode> lines, Map<String, LedgerTokenUsage> tokensByModel) {
        int delivered = 0;
        int awaitingHuman = 0;
        int aborted = 0;
        int revoked = 0;
        int outageCount = 0;
        Duration outageDuration = Duration.ZERO;
        for (JsonNode line : lines) {
            String type = line.path("type").asText(null);
            if (remoteEpisode(type, line)) {
                // NFR-O3 of add-base-ref-resolution: a malformed durationMillis (missing or a
                // newer factory version's non-numeric shape) still counts the outage but adds
                // no duration, rather than dropping the line and crashing the render (FR6, FR3,
                // NFR-R1 of add-dashboard-page — the same forward-compat posture as outcomes).
                outageCount++;
                JsonNode durationMillis = line.path("durationMillis");
                if (durationMillis.isIntegralNumber()) {
                    outageDuration = outageDuration.plusMillis(durationMillis.longValue());
                }
                continue;
            }
            if (!"taskOutcome".equals(type)) {
                continue;
            }
            TaskOutcome outcome = parseOutcome(line.path("outcome").asText(null));
            if (outcome == null) {
                // Missing or unrecognized outcome (e.g. written by a newer factory
                // version): skip the line and process the rest, never crash the
                // render (FR6, FR3, NFR-R1 of add-dashboard-page).
                continue;
            }
            switch (outcome) {
                case DELIVERED -> delivered++;
                case AWAITING_HUMAN -> awaitingHuman++;
                case ABORTED -> aborted++;
                case REVOKED -> revoked++;
            }
            accumulateTokens(line.path("tokensByModel"), tokensByModel);
        }
        return new DayOutcomeCounts(
                date, new OutcomeCounts(delivered, awaitingHuman, aborted, revoked), outageCount, outageDuration);
    }

    /**
     * NFR-O2 of add-sandbox-base-image: a closed remote episode is a {@code daemonCondition} line
     * naming the remote, or a {@code remoteOutage} line a daemon wrote before the conditions; a
     * precondition's episode is no remote outage and adds nothing to the day's outage count.
     */
    private static boolean remoteEpisode(@Nullable String type, JsonNode line) {
        return "remoteOutage".equals(type)
                || ("daemonCondition".equals(type)
                        && ConditionTokens.REMOTE.equals(line.path("condition").asText(null)));
    }

    private static void accumulateTokens(JsonNode tokensNode, Map<String, LedgerTokenUsage> totals) {
        if (!tokensNode.isObject()) {
            return;
        }
        tokensNode
                .properties()
                .forEach(entry -> totals.merge(entry.getKey(), toTokenUsage(entry.getValue()), LedgerAggregator::sum));
    }

    private static LedgerTokenUsage toTokenUsage(JsonNode node) {
        return new LedgerTokenUsage(
                node.path("input").asLong(0),
                node.path("output").asLong(0),
                node.path("cacheCreation").asLong(0),
                node.path("cacheRead").asLong(0));
    }

    private static LedgerTokenUsage sum(LedgerTokenUsage a, LedgerTokenUsage b) {
        return new LedgerTokenUsage(
                a.input() + b.input(),
                a.output() + b.output(),
                a.cacheCreation() + b.cacheCreation(),
                a.cacheRead() + b.cacheRead());
    }

    /**
     * The {@link TaskOutcome} a raw {@code taskOutcome.outcome} names, or {@code null} when missing
     * or unrecognized, so {@link #dayRow} skips the line and a newer version's outcome never crashes
     * the render (FR6, NFR-R1 of add-dashboard-page).
     */
    private static @Nullable TaskOutcome parseOutcome(@Nullable String outcome) {
        if (outcome == null) {
            return null;
        }
        return switch (outcome) {
            case "delivered" -> TaskOutcome.DELIVERED;
            case "awaitingHuman" -> TaskOutcome.AWAITING_HUMAN;
            case "aborted" -> TaskOutcome.ABORTED;
            case "revoked" -> TaskOutcome.REVOKED;
            default -> null;
        };
    }
}
