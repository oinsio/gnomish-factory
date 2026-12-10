package com.github.oinsio.gnomish.app.take;

import com.github.oinsio.gnomish.app.condition.ProviderConditionView;
import com.github.oinsio.gnomish.app.port.tracker.ReadyTask;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Random;
import java.util.function.IntSupplier;

/**
 * The constants a feed read is graded against, and the two gradings themselves: {@link
 * FeedPolicy#selectClaimCandidates}'s eligibility filter (design D2) and the per-candidate {@link
 * OpenFrontGate} re-check inside the claim walk. Held for their lifetime by the two claim paths that
 * grade a ready listing — {@code serve}'s {@code FeedCycle} and bare {@code take}'s {@code
 * BareTakeClaimWalk} — which never use the constants for anything else.
 *
 * <p>Owned as one object rather than four arguments because four of one signature's parameters
 * buying one decision is what process-invariants.md's parameter-count limit exists to stop. {@code
 * backoffBase} and {@code backoffCap} are also two adjacent {@link Duration}s, a transposition a
 * caller could make silently; named components cannot be swapped unnoticed.
 *
 * <p>Implements D2 of add-factory-serve; FR9 of add-subscription-limit-gate (the folded view a
 * selection is graded on).
 *
 * @param backoffBase the abort-backoff lower bound (design D10 of add-tracker-port)
 * @param backoffCap the abort-backoff upper bound
 * @param wipLimit the WIP limit W (FR6) — the open-front ceiling both gradings apply
 * @param random the head-zone pick source; seeded in specs, so selection is deterministic
 */
public record FeedSelection(Duration backoffBase, Duration backoffCap, int wipLimit, Random random) {

    /**
     * The candidates of one feed read: the backoff filter, the held-task skip, the head-zone pick and
     * the WIP ceiling, applied at instant {@code now} (design D2; D7 of add-subscription-limit-gate).
     *
     * @param readyTasks the raw feed read; never null
     * @param conditions the folded view of the provider conditions this read is graded on; never null
     * @param now the instant the read is graded at; never null
     * @param openFrontCount how many tasks this instance already has open
     * @return the claim candidates in claim order; never null
     */
    public List<ReadyTask> candidates(
            List<ReadyTask> readyTasks, ProviderConditionView conditions, Instant now, int openFrontCount) {
        return FeedPolicy.selectClaimCandidates(readyTasks, this, conditions, now, openFrontCount);
    }

    /**
     * Whether {@code candidate} still passes the open-front gate at the moment it is reached in the
     * claim walk — the count is re-read per candidate, since a claim earlier in the walk moves it.
     *
     * @param candidate the candidate about to be claimed; never null
     * @param openFrontCount the live open-front count, re-read on each call; never null
     * @return true when the claim may proceed
     */
    public boolean isStillEligible(ReadyTask candidate, IntSupplier openFrontCount) {
        return OpenFrontGate.isStillEligible(candidate, openFrontCount, wipLimit);
    }
}
