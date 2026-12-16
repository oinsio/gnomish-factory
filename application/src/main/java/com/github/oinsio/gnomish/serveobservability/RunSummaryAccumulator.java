package com.github.oinsio.gnomish.serveobservability;

import com.github.oinsio.gnomish.domain.engine.TokenUsage;
import com.github.oinsio.gnomish.domain.engine.UsageFold;
import com.github.oinsio.gnomish.status.TaskSummary;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The drain run's in-memory {@code runSummary} accumulator (design D6, FR13): a mutable,
 * thread-safe sink that {@code TakeSlotRunner} feeds beside {@code DrainReport#record} — the
 * same write point (design D6: "beside {@code DrainReport}"). {@code ServeShutdownWiring}
 * attaches a fresh instance only for a {@code --drain} run, mirroring {@code DrainReport}'s own
 * drain-only attachment; an ordinary {@code serve} run never attaches one, so nothing
 * accumulates and no {@code runSummary} line can ever be built for a standing stop (FR13).
 *
 * <p>A consumer of the pickup's usage (design D5 as amended, D11 row 2 of
 * fix-untruthful-operator-reports): it is fed the {@link TaskSummary} of each slot result — the
 * one the result's {@code taskOutcome} line is assembled from — counts it by its outcome, and adds
 * its {@link TaskSummary#pickupUsage()} per model through the one {@link UsageFold}, never by a sum
 * of this class's own. A task with rounds recorded before the run, or one parked, returned and
 * taken again within it, therefore books on the run only what each pickup spent. A result with no
 * summary (no engine run) is never handed here. {@link #counts()} and {@link
 * #pickupTokensByModel()} are read once, at the {@code runSummary} write point, when the drain run
 * completes — the ledger is never read back to build them (design D5 of add-serve-observability).
 *
 * <p>Implements FR13, D6 of add-serve-observability; FR17 of define-executor-contract; FR14 of
 * add-subscription-limit-gate; FR15 of fix-untruthful-operator-reports.
 */
public final class RunSummaryAccumulator {

    private int delivered;
    private int awaitingHuman;
    private int aborted;
    private int revoked;
    private Map<String, TokenUsage> pickupTokensByModel = Map.of();

    /**
     * Records {@code summary}'s contribution to the run's totals: one count for its outcome and its
     * pickup's tokens. A summary without a state (design D14 of fix-untruthful-operator-reports)
     * adds its count and no tokens, since its pickup usage is empty. Safe to call from any number
     * of concurrently-finishing slot threads.
     *
     * @param summary the summary of the slot's terminal result; never null
     */
    public synchronized void record(TaskSummary summary) {
        switch (summary.outcome()) {
            case DELIVERED -> delivered++;
            case AWAITING_HUMAN -> awaitingHuman++;
            case ABORTED -> aborted++;
            case REVOKED -> revoked++;
        }
        pickupTokensByModel = UsageFold.addByModel(pickupTokensByModel, UsageFold.byModel(summary.pickupUsage()));
    }

    /** A snapshot of the outcome counters accumulated so far; never null. */
    public synchronized OutcomeCounts counts() {
        return new OutcomeCounts(delivered, awaitingHuman, aborted, revoked);
    }

    /** A snapshot of the pickups' token sums accumulated so far, keyed by model id; never null. */
    public synchronized Map<String, LedgerTokenUsage> pickupTokensByModel() {
        var ledger = new LinkedHashMap<String, LedgerTokenUsage>();
        pickupTokensByModel.forEach((model, usage) -> ledger.put(model, LedgerTokenUsage.of(usage)));
        return Map.copyOf(ledger);
    }
}
