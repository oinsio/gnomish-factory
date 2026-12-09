package com.github.oinsio.gnomish.app.serve;

import com.github.oinsio.gnomish.app.condition.ProviderConditionView;
import com.github.oinsio.gnomish.app.condition.ProviderConditions;
import org.jspecify.annotations.Nullable;

/**
 * The feed's one hold question for one cycle, "may this cycle claim" (design D7, D11 of
 * add-subscription-limit-gate; the single-owner row "The feed's hold question"): {@link #holds}
 * composes the daemon's own conditions ({@link DaemonConditions#anyOpen}, ADR 0019) with the
 * provider conditions of the tracker — a condition in force for this factory that covers every
 * model. The two are two rules with two truth owners, and this is the one place they meet: {@link
 * FeedCycle#held} and {@link FeedCycle#claimOrAbandon} both ask here, and {@code FeedHoldOwnerSpec}
 * keeps {@code anyOpen} called from {@link #holds} only.
 *
 * <p><b>One listing per cycle</b> (NFR-P1, D11): an instance lives for one feed cycle and lists the
 * open conditions at most once, on the first ask the daemon's conditions do not answer; every later
 * ask of the cycle reads the same view — {@link #conditions}, which the cycle's selection also
 * reads to skip a held task (FR9). A cycle the daemon's conditions hold lists nothing — a held
 * feed reads nothing from the tracker (D19 of add-sandbox-base-image). The memo is the cycle's own:
 * an instance is built per cycle by {@link FeedCycle#cycleHold} and used on that cycle's thread
 * only, so it is never shared.
 *
 * <p>The listing runs through the feed's {@link FeedOutageRetry}, as the poll does: an outage is
 * retried with backoff, and an operator precondition refusal opens its daemon condition, which
 * holds the cycle. A condition covering only some models does not hold the feed: the round gate
 * refuses the rounds it covers (D7). An unreadable record holds nothing (NFR-S1).
 *
 * <p>Every fresh listing is handed to the daemon's {@link ProviderHoldLog}, which keeps its state
 * across cycles and writes the hold's edges (NFR-O1, D11): a cycle that lists nothing — held by a
 * daemon condition, or refused — tells it nothing, so the last edge it wrote stands.
 *
 * <p>Implements FR7, FR9, NFR-O1, NFR-P1 of add-subscription-limit-gate.
 */
final class FeedHold {

    private final DaemonConditions daemon;
    private final ProviderConditions provider;
    private final FeedOutageRetry outageRetry;
    private final ProviderHoldLog holdLog;
    private @Nullable ProviderConditionView view;

    /**
     * @param daemon the daemon's own conditions; never null
     * @param provider the folded view's owner, over the startup law and the factory's accounts;
     *     never null
     * @param outageRetry the feed's tracker-outage retry the listing runs through; never null
     * @param holdLog the daemon's operator lines about provider conditions, told every fresh
     *     listing; never null
     */
    FeedHold(
            DaemonConditions daemon,
            ProviderConditions provider,
            FeedOutageRetry outageRetry,
            ProviderHoldLog holdLog) {
        this.daemon = daemon;
        this.provider = provider;
        this.outageRetry = outageRetry;
        this.holdLog = holdLog;
    }

    /**
     * Whether the feed is held this cycle: a daemon condition is open, or a provider condition
     * covering every model is in force for this factory.
     *
     * @return true when the cycle must claim nothing
     * @throws InterruptedException if the feed thread is interrupted mid-outage-retry of the listing
     */
    boolean holds() throws InterruptedException {
        if (daemon.anyOpen()) {
            return true;
        }
        ProviderConditionView read = conditions();
        // A null view: the refusal opened its daemon condition, which holds the cycle.
        return read == null || read.holdsEveryModel();
    }

    /**
     * The cycle's folded view of the provider conditions, listed on the first ask and kept for the
     * cycle: the view {@link #holds} judged, and the one the cycle's selection skips held tasks by
     * (FR9, D7 of add-subscription-limit-gate), so a cycle lists the conditions once (NFR-P1).
     *
     * @return the view, or {@code null} when the listing was refused and opened a daemon condition —
     *     a feed that cannot list the conditions claims nothing in that cycle (D11)
     * @throws InterruptedException if the feed thread is interrupted mid-outage-retry of the listing
     */
    @Nullable
    ProviderConditionView conditions() throws InterruptedException {
        if (view == null) {
            view = outageRetry.runHolding("feed conditions", provider::read, daemon::reportRefusal, null);
            if (view != null) {
                holdLog.observe(view);
            }
        }
        return view;
    }
}
