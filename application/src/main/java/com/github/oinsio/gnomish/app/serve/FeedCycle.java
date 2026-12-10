package com.github.oinsio.gnomish.app.serve;

import com.github.oinsio.gnomish.app.condition.ProviderConditionView;
import com.github.oinsio.gnomish.app.port.tracker.ClaimResult;
import com.github.oinsio.gnomish.app.port.tracker.ReadyTask;
import com.github.oinsio.gnomish.app.port.tracker.TaskRef;
import com.github.oinsio.gnomish.app.take.FeedPolicy;
import com.github.oinsio.gnomish.app.take.FeedSelection;
import com.github.oinsio.gnomish.app.take.FinishedDecline;
import com.github.oinsio.gnomish.app.take.OpenFrontGate;
import com.github.oinsio.gnomish.logtext.MdcAwareThread;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import com.github.oinsio.gnomish.status.AnchorLog;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One feed cycle's poll-and-claim mechanics (design D1, D2, D5): the tracker poll, {@link
 * FeedPolicy#selectClaimCandidates} eligibility filter, and the claim-race walk with fall-through
 * on a lost race or a per-candidate {@link OpenFrontGate} rejection — shared verbatim by {@link
 * FeedAutomaton#step()} and {@link FeedAutomaton#drain()}. Extracted only to keep {@link
 * FeedAutomaton} within the file-size limit (process-invariants.md); holds no state of its own
 * beyond its collaborators — two of which, {@link FeedStateLogger} and {@link FinishedDecline},
 * carry the log-plane latches that keep a repeating poll from repeating its lines.
 *
 * <p>Both {@link #poll} and {@link #claimOrAbandon} run their tracker calls through {@link
 * FeedOutageRetry} (NFR-R3), so a sustained outage is retried with backoff in both automaton paths.
 *
 * <p>The claim walk also guards the one shape the zombie fence cannot: a candidate that still
 * occupies a local slot (its claim was self-reaped after an abnormal heartbeat death while the old
 * slot keeps running) is skipped with a WARN, never re-claimed by this instance (FR2 of
 * fix-reaper-idle-liveness, design D6).
 *
 * <p>{@link #held} drives {@link DaemonConditions#probeDue} forward every cycle — whether or
 * not the poll yields any claim candidates — and both it and {@link #claimOrAbandon} ask the
 * cycle's one hold question, {@link FeedHold#holds} (D7, D11 of add-subscription-limit-gate): a
 * held cycle abandons the reserved permit with NO tracker claim call at all (FR14, NFR-R3 of
 * add-base-ref-resolution), and the provider conditions are listed once per cycle (NFR-P1).
 *
 * <p>Implements FR5, FR9, D1, D2, D5, NFR-R3 of add-factory-serve. Implements FR2 of
 * fix-reaper-idle-liveness (design D6). Implements FR14, NFR-R3 of add-base-ref-resolution; FR7, NFR-P1
 * of add-subscription-limit-gate.
 *
 * @param feed the tracker, with the instance identity every claim is made under
 * @param slotLedger the WIP permit ledger this cycle acquires, assigns and abandons against
 * @param slotRunner what a claimed task is handed to, on a virtual thread of its own
 * @param selection the constants a feed read is graded against, and the two gradings themselves
 * @param stateLogger the once-per-transition feed-state log plane (NFR-O1, UX2)
 * @param resilience the cycle's outage retry, terminal-status sweep, and the daemon's and the
 *     provider conditions (FR14 of add-base-ref-resolution, FR7 of add-subscription-limit-gate)
 */
record FeedCycle(
        FeedTracker feed,
        SlotLedger slotLedger,
        SlotRunner slotRunner,
        FeedSelection selection,
        FeedStateLogger stateLogger,
        FeedResilience resilience) {

    private static final Logger log = LoggerFactory.getLogger(FeedCycle.class);

    /** One poll's raw feed plus the eligibility-filtered candidates. */
    record Poll(List<ReadyTask> readyTasks, int openFrontCount, Instant now, List<ReadyTask> candidates) {}

    /** A fresh hold question for one cycle: the cycle asks it in {@link #held} and {@link #claimOrAbandon}. */
    FeedHold cycleHold() {
        return resilience.cycleHold();
    }

    /**
     * Advances every due probe and asks the cycle's hold question (FR14 of add-base-ref-resolution;
     * D19 of add-sandbox-base-image as amended 2026-10-25; FR7 of add-subscription-limit-gate). Asked
     * before the ready listing, every cycle: the probes are tracker-free, and a cycle a daemon
     * condition holds reads nothing from the tracker.
     *
     * @param hold this cycle's hold question; never null
     * @return true when the cycle must claim nothing
     * @throws InterruptedException if the feed thread is interrupted mid-outage-retry of the listing
     */
    boolean held(FeedHold hold) throws InterruptedException {
        resilience.conditions().probeDue();
        return hold.holds();
    }

    /**
     * Polls the tracker once and applies the eligibility filter (design D2) at {@code now}, over
     * {@code hold}'s view of the provider conditions, so a held task is skipped (FR9 of
     * add-subscription-limit-gate). The reads run through {@link FeedOutageRetry} (NFR-R3); a
     * refusal opens its condition and reads as an empty poll (FR18 of
     * migrate-verify-to-executor-contract), as does a refused listing of the conditions (D11).
     * Every observed {@code finished} entry is declined best-effort ({@link FinishedDecline}).
     *
     * @throws InterruptedException if the feed thread is interrupted mid-outage-retry (FR11)
     */
    Poll poll(Instant now, FeedHold hold) throws InterruptedException {
        Poll held = new Poll(List.of(), 0, now, List.of());
        ProviderConditionView conditions = hold.conditions();
        if (conditions == null) {
            return held;
        }
        return Objects.requireNonNull(resilience
                .outageRetry()
                .runHolding("feed poll", () -> read(now, conditions), resilience.conditions()::reportRefusal, held));
    }

    private Poll read(Instant now, ProviderConditionView conditions) {
        List<ReadyTask> readyTasks = feed.listReady();
        resilience.finishedDecline().declineObserved(feed.tracker(), readyTasks);
        int openFrontCount = feed.openFrontCount();
        return new Poll(
                readyTasks, openFrontCount, now, selection.candidates(readyTasks, conditions, now, openFrontCount));
    }

    /**
     * Attempts to claim one of {@code candidates}, abandoning the acquired permit on a lost race
     * (design D5) or assigning and starting a slot on success — the fall-through-with-no-sleep
     * behavior both {@link FeedAutomaton#step()} and {@link FeedAutomaton#drain()} share for a
     * non-empty candidate list. Only the {@link #attemptClaim} tracker walk ({@code claim} plus the
     * per-candidate {@code listOpen} re-check) runs through {@link FeedOutageRetry} (NFR-R3), so a
     * sustained outage there retries with backoff instead of propagating. The permit accounting that
     * follows ({@code assign}/{@code abandon}, slot launch, log) is deliberately kept <em>outside</em>
     * the retry: a bug there must surface rather than be retried as an outage, and a re-run of the
     * walk after an assign would read this instance's own claim as {@code Held} and strand it. A
     * refusal of the walk opens its condition and abandons the permit (FR18 of
     * migrate-verify-to-executor-contract).
     *
     * @param hold this cycle's hold question, the one {@link #held} asked; never null
     * @throws InterruptedException if the feed thread is interrupted mid-outage-retry (FR11)
     */
    void claimOrAbandon(List<ReadyTask> candidates, FeedHold hold) throws InterruptedException {
        // FR14, NFR-R3 of add-base-ref-resolution: a held cycle abandons the permit with no claim.
        if (hold.holds()) {
            resilience.conditions().claimReleasedWhileOpen();
            slotLedger.abandon();
            return;
        }
        TaskRef claimed = resilience
                .outageRetry()
                .runHolding("feed claim", () -> attemptClaim(candidates), resilience.conditions()::reportRefusal, null);
        if (claimed == null) {
            slotLedger.abandon();
        } else {
            slotLedger.assign(claimed);
            // One occupancy snapshot for both the anchor and the Full vantage point, taken before
            // startSlot(): the slot thread releases its permit when the task finishes, so reading
            // freeSlots() after the launch races that release — a fast task turns "this claim spent
            // the last slot" into "a slot is free", and the FULL line is silently lost (observed as
            // a CI-only flake in FeedAutomatonSpec).
            int freeSlotsAfterClaim = slotLedger.freeSlots();
            // FR2, FR8 of harden-logging-observability: the claim anchor precedes every engine
            // event of the task and carries its taskId (UX2); the scope closes before the slot
            // starts, so the finished task's id never leaks into the feed thread's next cycle.
            try (var ignored = MdcAwareThread.taskScope(claimed.id())) {
                AnchorLog.claimAcquired(claimed.id(), freeSlotsAfterClaim, slotLedger.totalSlots());
            }
            startSlot(claimed);
            stateLogger.onSlotFilled(freeSlotsAfterClaim, selection.wipLimit());
        }
    }

    private @Nullable TaskRef attemptClaim(List<ReadyTask> candidates) {
        // One occupancy snapshot per walk: only the feed thread assigns, so a ref absent here
        // cannot become occupied before this walk's own assign; a ref released mid-walk is just
        // skipped until the next cycle.
        Set<TaskRef> occupied = slotLedger.occupiedRefs();
        for (ReadyTask candidate : candidates) {
            if (occupied.contains(candidate.ref())) {
                // A Ready task still occupying a local slot is this instance's own zombie's task:
                // the heartbeat died and the standing reaper returned it while the old slot still
                // runs (fix-reaper-idle-liveness FR2, design D6). Never re-claim it — the
                // InstanceId-based fence cannot tell the old slot from a new same-instance claim,
                // and assign() would reject the ref. A foreign instance may claim it, fenced as
                // usual; this instance may again once the old slot releases.
                log.warn(
                        OperatorEvent.FEED_CANDIDATE_OCCUPIES_SLOT.head()
                                + "feed skips claim candidate {}: it still occupies a local slot"
                                + " (self-reaped after an abnormal heartbeat death?)",
                        candidate.ref().id());
                continue;
            }
            if (!selection.isStillEligible(candidate, feed::openFrontCount)) {
                continue;
            }
            ClaimResult claim = feed.claim(candidate.ref());
            if (claim instanceof ClaimResult.Acquired) {
                return candidate.ref();
            }
            // Held: another instance won the race for this entry — fall through (FR9).
        }
        return null;
    }

    private void startSlot(TaskRef claimed) {
        Thread.ofVirtual().name("gnomish-slot-" + claimed.id()).start(() -> {
            try {
                slotRunner.run(claimed);
            } finally {
                slotLedger.release(claimed);
            }
        });
    }
}
