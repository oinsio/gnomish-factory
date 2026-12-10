package com.github.oinsio.gnomish.app.take;

import com.github.oinsio.gnomish.app.condition.ProviderConditionView;
import com.github.oinsio.gnomish.app.port.tracker.ReadyTask;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Eligibility policy for claiming from a {@code listReady} feed, shared by
 * {@code serve} and bare auto {@code take} (design D2): applies the existing
 * abort-backoff filter ({@link BackoffPolicy#filterEligible}), skips a task
 * held by a provider condition in force for this factory ({@link
 * HeldTaskPolicy}, D7 of add-subscription-limit-gate), orders
 * returned tasks ahead of fresh ones (FR6 — returned tasks are claimable
 * always, outside the WIP limit), admits fresh tasks only while
 * {@code openFrontCount < wipLimit} (FR6), and applies a head-zone pick
 * (design D4) inside the group that leads (D21 of add-subscription-limit-gate):
 * a uniformly random draw among the first {@link #HEAD_ZONE_K} returned
 * entries when any is eligible, among the first {@link #HEAD_ZONE_K} fresh
 * ones otherwise, becomes the first claim candidate, with the remaining
 * eligible entries following in their original relative order, returned
 * before fresh, for claim-race fallthrough (FR9). A fresh task is therefore
 * never the first candidate while a returned one is eligible, whatever the
 * draw (FR19 of add-subscription-limit-gate). {@code finished} entries are excluded
 * defensively before that split (FR3, D4 of enforce-finish-terminality):
 * they are neither returned-priority nor fresh, and never interact with
 * the WIP gate.
 *
 * <p>This class is pure logic — like {@link BackoffPolicy}, it takes
 * {@code openFrontCount}, the {@link FeedSelection} constants and the folded
 * view of the provider conditions as explicit parameters rather than reading
 * the tracker or {@code factory.tracker.wip-limit} itself.
 * Supplying a fresh {@code openFrontCount} before every claim attempt (the
 * per-claim re-check of design D5) and reading {@code wipLimit} from
 * configuration are the caller's job.
 *
 * <p>Implements FR6, FR9, NFR-C1, D2, D4 of add-factory-serve, and FR3, D4
 * of enforce-finish-terminality — the WIP gate that drops fresh entries
 * once {@code openFrontCount >= wipLimit} is what caps the tokens a runaway
 * queue can burn, and the defensive {@code finished} exclusion keeps
 * terminated tasks out of both the returned and fresh paths. Implements
 * FR9, NFR-S1 of add-subscription-limit-gate (the held-task skip), and
 * FR19, D21 of add-subscription-limit-gate (the pick stays inside its group).
 */
public final class FeedPolicy {

    /** Head-zone width per design D4: a fixed constant, not configuration. */
    public static final int HEAD_ZONE_K = 5;

    /**
     * Caps how many head-of-queue entries one {@code listReady} feed read returns, shared by bare
     * auto {@code take} and every {@code serve} feed cycle (design D2). In the common case only
     * the first entry is ever claimed; the rest exist to give the claim-race/backoff fallback walk
     * enough candidates without a second tracker round-trip. No spec or design fixes a number: 20
     * comfortably covers "several tasks concurrently backed off or raced" without over-fetching
     * from the adapter on every read.
     */
    public static final int FEED_LIMIT = 20;

    private FeedPolicy() {}

    /**
     * Computes the ordered list of claim candidates for one feed cycle.
     *
     * <p>Order: {@code readyTasks} is backoff-filtered (D10), then every
     * entry held by a provider condition in force for this factory is
     * skipped ({@link HeldTaskPolicy#isHeld}, D7 of
     * add-subscription-limit-gate), then any {@code finished} entry is dropped defensively (FR3, D4 of
     * enforce-finish-terminality) before the remainder is split into
     * returned (including a task carrying a held fact,
     * {@link HeldTaskPolicy#givenBack}) and fresh preserving each group's relative adapter order;
     * fresh entries are dropped entirely when {@code openFrontCount >=
     * wipLimit} (FR6). A head-zone pick (D4) is then drawn inside the group
     * that leads (D21 of add-subscription-limit-gate): over the first
     * {@code min(HEAD_ZONE_K, size)} returned entries when any is eligible,
     * over the first {@code min(HEAD_ZONE_K, size)} admitted fresh entries
     * otherwise; the drawn entry, chosen uniformly via {@code random}, is
     * moved to the front, and every other entry keeps its original relative
     * order behind it, returned before fresh, so a caller that falls through
     * the list on a lost claim race reproduces the oldest-first soft
     * preference (FR9) and no fresh entry ever precedes a returned one
     * (FR19).
     *
     * @param readyTasks the adapter's {@code listReady} result, in queue
     *     order; never null
     * @param selection the backoff shape, the WIP limit W (fresh tasks are
     *     eligible only while {@code openFrontCount < wipLimit}) and the
     *     head-zone pick's source of randomness — a seeded instance makes
     *     selection deterministic for tests; never null
     * @param conditions the folded view of the provider conditions the read
     *     is graded on: a task held by a condition in force here is skipped
     *     ({@link HeldTaskPolicy}); never null
     * @param now the instant to evaluate backoff against; never null
     * @param openFrontCount the current count of open fronts
     *     ({@code Working} + {@code AwaitingHuman}), supplied fresh by the
     *     caller (design D5's per-claim re-check is the caller's
     *     responsibility, not this method's)
     * @return the ordered claim-candidate list — empty iff nothing is
     *     eligible after backoff filtering and the WIP gate; never null
     */
    public static List<ReadyTask> selectClaimCandidates(
            List<ReadyTask> readyTasks,
            FeedSelection selection,
            ProviderConditionView conditions,
            Instant now,
            int openFrontCount) {
        List<ReadyTask> eligible =
                BackoffPolicy.filterEligible(readyTasks, selection.backoffBase(), selection.backoffCap(), now);
        List<ReadyTask> unheld = HeldTaskPolicy.filterUnheld(eligible, conditions);
        List<ReadyTask> returned = new ArrayList<>();
        List<ReadyTask> fresh = new ArrayList<>();
        for (ReadyTask task : unheld) {
            if (task.finished()) {
                continue;
            }
            if (HeldTaskPolicy.givenBack(task)) {
                returned.add(task);
            } else {
                fresh.add(task);
            }
        }
        if (openFrontCount >= selection.wipLimit()) {
            fresh.clear();
        }
        List<ReadyTask> result = new ArrayList<>(returned.size() + fresh.size());
        if (returned.isEmpty()) {
            result.addAll(headZonePick(fresh, selection.random()));
        } else {
            result.addAll(headZonePick(returned, selection.random()));
            result.addAll(fresh);
        }
        return result;
    }

    /**
     * Draws one of the first {@code min(HEAD_ZONE_K, size)} entries of {@code group} uniformly via
     * {@code random} and moves it to the front; the others keep their relative order (D4 of
     * add-factory-serve). The caller hands it the group that leads, never the combined list (D21 of
     * add-subscription-limit-gate).
     */
    private static List<ReadyTask> headZonePick(List<ReadyTask> group, Random random) {
        if (group.isEmpty()) {
            return List.of();
        }
        int pickIndex = random.nextInt(Math.min(HEAD_ZONE_K, group.size()));
        List<ReadyTask> result = new ArrayList<>(group.size());
        result.add(group.get(pickIndex));
        for (int i = 0; i < group.size(); i++) {
            if (i != pickIndex) {
                result.add(group.get(i));
            }
        }
        return result;
    }
}
