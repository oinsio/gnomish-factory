package com.github.oinsio.gnomish.dashboard;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.oinsio.gnomish.serveobservability.LedgerTokenUsage;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The history window's tokens, gathered line by line as {@link LedgerAggregator} walks the window:
 * the sum of every counted {@code taskOutcome} line's {@code pickupTokensByModel}, its grand total,
 * and the number of counted lines of an older format, which carry no such field (design D5 of
 * fix-untruthful-operator-reports). An older line carries the task's whole usage as {@code
 * tokensByModel}; adding it would count a returned task once per pickup, so it adds no tokens and is
 * only counted, for the page to say so.
 *
 * <p>One instance per aggregation; not thread-safe, never shared.
 *
 * <p>Implements FR7 of fix-untruthful-operator-reports; FR6 of add-dashboard-page.
 */
final class HistoryTokens {

    private static final String PICKUP_TOKENS_FIELD = "pickupTokensByModel";

    private final Map<String, LedgerTokenUsage> byModel = new LinkedHashMap<>();
    private int olderFormatLines;

    /** Adds the tokens of one counted {@code taskOutcome} line, or counts it as an older line. */
    void add(JsonNode taskOutcomeLine) {
        if (!taskOutcomeLine.has(PICKUP_TOKENS_FIELD)) {
            olderFormatLines++;
            return;
        }
        JsonNode tokens = taskOutcomeLine.path(PICKUP_TOKENS_FIELD);
        if (!tokens.isObject()) {
            return;
        }
        tokens.properties()
                .forEach(entry -> byModel.merge(entry.getKey(), toTokenUsage(entry.getValue()), HistoryTokens::sum));
    }

    /** The history view over {@code perDay} with the tokens gathered so far. */
    LedgerHistoryView view(List<DayOutcomeCounts> perDay) {
        return new LedgerHistoryView(perDay, byModel, grandTotal(), olderFormatLines);
    }

    /** The card's grand total, summed here so the renderer adds nothing (D10); overflow fails loudly. */
    private long grandTotal() {
        long total = 0L;
        for (LedgerTokenUsage usage : byModel.values()) {
            total = Math.addExact(
                    total,
                    Math.addExact(
                            Math.addExact(usage.input(), usage.output()),
                            Math.addExact(usage.cacheCreation(), usage.cacheRead())));
        }
        return total;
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
}
