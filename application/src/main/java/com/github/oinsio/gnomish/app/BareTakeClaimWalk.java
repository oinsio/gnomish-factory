package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.condition.ProviderCondition;
import com.github.oinsio.gnomish.app.condition.ProviderConditionView;
import com.github.oinsio.gnomish.app.condition.ProviderHoldTexts;
import com.github.oinsio.gnomish.app.port.tracker.ClaimResult;
import com.github.oinsio.gnomish.app.port.tracker.InstanceId;
import com.github.oinsio.gnomish.app.port.tracker.ReadyTask;
import com.github.oinsio.gnomish.app.port.tracker.Tracker;
import com.github.oinsio.gnomish.app.take.BackoffPolicy;
import com.github.oinsio.gnomish.app.take.FeedPolicy;
import com.github.oinsio.gnomish.app.take.FeedSelection;
import com.github.oinsio.gnomish.app.take.HeldTaskPolicy;
import com.github.oinsio.gnomish.app.take.OpenFrontGate;
import com.github.oinsio.gnomish.app.take.TakeResult;
import com.github.oinsio.gnomish.status.AnchorLog;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.time.InstantSource;
import java.util.List;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * The candidate-selection-and-claim heart of {@link TakeBareAuto} (FR6, FR9, NFR-C1, D2, D4, D5 of
 * add-factory-serve): given the ready-queue snapshot and open-front count, delegates to {@link
 * FeedPolicy} to filter abort backoff, prefer returned tasks, and head-zone-pick candidates (D2,
 * D4), then walks the ordered list attempting to claim each — re-checking the open-front gate per
 * candidate ({@link OpenFrontGate}, D5) — until either a claim succeeds (processing that one task to
 * its terminal result) or every eligible entry has lost its claim race. Extracted from {@link
 * TakeBareAuto} for file size; that class fetches the snapshot and delegates the decision here.
 *
 * <p>The one place that names why a bare take found nothing eligible ({@link #emptyCandidatesResult}):
 * {@link TakeResult.EmptyQueue} carries no fields, so its reason is logged where it is decided —
 * one INFO line telling an empty ready queue from one hidden entirely by abort backoff (F76 of
 * tighten-spec-contract).
 *
 * <p>The provider conditions (D7, D11 of add-subscription-limit-gate) are read once per bare take,
 * by {@link TakeBareAuto}, and handed here as one folded view: a condition covering every model in
 * force for this factory makes the run a clean no-op naming it ({@link #heldEveryModel}), and a task
 * held by a condition in force here is skipped by the selection ({@link FeedPolicy}).
 *
 * <p>Implements FR10, NFR-C1, NFR-O1 of add-tracker-port. Implements FR6, FR9, NFR-C1, D2, D4, D5
 * of add-factory-serve. Implements FR7, FR9 of add-subscription-limit-gate.
 */
record BareTakeClaimWalk(
        TakeClaimAndWork claimAndWork,
        String taskIdMdcKey,
        FeedSelection selection,
        InstantSource clock,
        ProviderHoldTexts texts) {

    private static final Logger log = LoggerFactory.getLogger(BareTakeClaimWalk.class);

    /**
     * Selects claim candidates from {@code readyTasks} and walks them (see class javadoc): returns
     * the {@link TakeResult} of the one claimed-and-worked task beside its {@link
     * com.github.oinsio.gnomish.app.port.tracker.TaskRef}, or a terminal empty/skip result with no
     * ref when no candidate could be claimed (design D3 of fix-untruthful-operator-reports, as
     * amended: the claimed task reaches the summary as a value).
     *
     * @param conditions the folded view of the provider conditions this run read once: a task held
     *     by a condition in force here is not a candidate (FR9 of add-subscription-limit-gate)
     */
    BareTakeResult resolve(
            RunOrder run,
            Tracker tracker,
            InstanceId instanceId,
            List<ReadyTask> readyTasks,
            int openFrontCount,
            ProviderConditionView conditions) {
        List<ReadyTask> candidates = selection.candidates(readyTasks, conditions, clock.instant(), openFrontCount);

        if (candidates.isEmpty()) {
            return BareTakeResult.unclaimed(emptyCandidatesResult(readyTasks, openFrontCount, conditions));
        }

        for (ReadyTask candidate : candidates) {
            if (!selection.isStillEligible(candidate, () -> tracker.listOpen().size())) {
                // The open-front count grew past wipLimit since the initial snapshot (design D5):
                // skip this fresh candidate without treating it as a claim-race loss.
                continue;
            }
            var claim = tracker.claim(candidate.ref(), instanceId.value());
            if (claim instanceof ClaimResult.Acquired) {
                // NFR-O1: only the candidate actually claimed gets the taskId MDC key — candidates
                // merely considered and lost to a race are never tagged, since this instance never
                // ends up acting on them.
                MDC.put(taskIdMdcKey, candidate.ref().id());
                // FR2 of harden-logging-observability: the same anchor form the serve feed emits,
                // from the second claim path. A bare take is a one-slot instance that this claim
                // has just filled, so it reports no free slot out of one — the identical fact the
                // feed states about its own ledger, not a placeholder.
                AnchorLog.claimAcquired(candidate.ref().id(), 0, 1);
                // The order for an already-claimed task is assembled by its one owner (FR6 of
                // collapse-composition-roots), shared with the serve slot runner.
                return BareTakeResult.claimed(
                        candidate.ref(), claimAndWork.workClaimed(run, candidate.ref(), tracker, instanceId));
            }
            // Held: another instance won the race for this entry between the feed read and this
            // claim attempt — fall through to the next eligible candidate (see class javadoc).
        }
        return BareTakeResult.unclaimed(new TakeResult.Skipped(
                UntrustedText.factory("every eligible task in the queue was already claimed by another instance —"
                        + " nothing to take this run")));
    }

    /**
     * The result of a bare take a condition covering every model holds (FR7, D7 of
     * add-subscription-limit-gate, scenario "Bare take under an all-model condition is a clean
     * no-op"): it claims nothing and reads no ready task, and since {@link TakeResult.EmptyQueue}
     * carries no reason, the condition is named here, in one INFO line — the clean cron no-op,
     * exit 0.
     *
     * @param conditions the run's folded view; {@link ProviderConditionView#holdsEveryModel()} is true
     * @return the empty-queue result, which claimed nothing
     */
    BareTakeResult heldEveryModel(ProviderConditionView conditions) {
        log.info(
                "bare take: nothing eligible: a provider condition covering every model is in force: {}",
                named(conditions.inForce()));
        return BareTakeResult.unclaimed(new TakeResult.EmptyQueue());
    }

    /**
     * Distinguishes, up front from the {@link FeedPolicy} result, the ways the candidate list can
     * come back empty (design D2): a structurally empty backoff-eligible queue ({@link
     * TakeResult.EmptyQueue}); backoff-eligible tasks every one of which a provider condition in
     * force here holds ({@link TakeResult.EmptyQueue}, naming the conditions — FR9 of
     * add-subscription-limit-gate); versus tasks that existed but were entirely fresh and WIP-blocked
     * ({@link TakeResult.Skipped} naming the WIP limit, FR6's "WIP limit blocks a fresh start"
     * scenario). The per-claim {@link OpenFrontGate} re-check inside the claim loop is a narrower,
     * later concern (bounding race overshoot, D5) and does not redefine this boundary.
     *
     * <p>An {@code EmptyQueue} is named here, in one INFO line, since the result itself carries no
     * reason: either the ready queue was empty, or every ready task was inside its abort backoff
     * (FR10 of add-tracker-port, scenario "Nothing eligible is a clean no-op naming the reason"), or
     * held by a provider condition in force.
     */
    private TakeResult emptyCandidatesResult(
            List<ReadyTask> readyTasks, int openFrontCount, ProviderConditionView conditions) {
        List<ReadyTask> backoffEligible = BackoffPolicy.filterEligible(
                readyTasks, selection.backoffBase(), selection.backoffCap(), clock.instant());
        if (backoffEligible.isEmpty()) {
            if (readyTasks.isEmpty()) {
                log.info("bare take: nothing eligible: the ready queue is empty");
            } else {
                log.info(
                        "bare take: nothing eligible: every one of {} ready task(s) is inside its abort backoff",
                        readyTasks.size());
            }
            return new TakeResult.EmptyQueue();
        }
        List<ReadyTask> unheld = HeldTaskPolicy.filterUnheld(backoffEligible, conditions);
        if (unheld.isEmpty()) {
            log.info(
                    "bare take: nothing eligible: every one of {} ready task(s) outside backoff is held by a"
                            + " provider condition in force: {}",
                    backoffEligible.size(),
                    named(backoffEligible.stream()
                            .flatMap(task -> HeldTaskPolicy.holdingCondition(task, conditions).stream())
                            .distinct()
                            .toList()));
            return new TakeResult.EmptyQueue();
        }
        return new TakeResult.Skipped(UntrustedText.factory("WIP limit reached: " + openFrontCount
                + " open front(s) at or above the configured limit of " + selection.wipLimit() + " — "
                + unheld.size()
                + " fresh task(s) waiting for a front to close; no returned tasks are ready"));
    }

    /**
     * The conditions as one phrase, each named as the daemon's line names it — the account, the hold's
     * facts with its reset time in the operator's zone and in UTC, and its condition tasks — by the
     * one renderer of those texts (UX4 of add-subscription-limit-gate).
     */
    private String named(List<ProviderCondition> conditions) {
        return conditions.stream().map(texts::holding).collect(Collectors.joining("; "));
    }
}
