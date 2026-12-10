package com.github.oinsio.gnomish.app.serve;

import com.github.oinsio.gnomish.app.condition.ProviderConditions;
import com.github.oinsio.gnomish.app.condition.ProviderHoldTexts;
import com.github.oinsio.gnomish.app.port.run.ProviderHoldLine;
import com.github.oinsio.gnomish.app.port.tracker.InstanceId;
import com.github.oinsio.gnomish.app.port.tracker.Tracker;
import com.github.oinsio.gnomish.app.take.FinishedDecline;
import com.github.oinsio.gnomish.domain.engine.time.TimeEquipment;
import com.github.oinsio.gnomish.logtext.RepeatSuppressor;

/**
 * The serve feed's assembly object: builds a {@link FeedAutomaton} from the collaborators that used
 * to be constructed inside the automaton's own constructor — {@link FeedTracker}, {@link
 * FeedOutageRetry}, {@link FeedResilience}, {@link FeedCycle} and {@link FeedViewTracker} — over the
 * timing equipment held here as fields (design D7 of add-parameter-count-gate; the
 * fields-not-parameters shape of {@code process-invariants.md}). {@link #feedAutomaton} takes only
 * the per-automaton job.
 *
 * <p>The one door into the automaton from outside this package: {@link FeedAutomaton}'s constructor
 * is package-private and takes the built {@link FeedCycle} and {@link FeedViewTracker} as values, so
 * nothing but this class can assemble one. Public because the composition root's {@code
 * ServeAssembly} lives one package up.
 *
 * <p>An assembly object in the sense of {@code testing.md}: it carries no decision, so it has no
 * spec of its own and is listed in this module's {@code pitest { excludedClasses }}; {@code
 * ServeRuntimeWiringSpec} and {@code FeedAutomatonOutageIntegrationSpec} in {@code :bootstrap} drive
 * it on the real flow.
 *
 * <p>Implements FR6 of add-parameter-count-gate; FR7, NFR-O1 of add-subscription-limit-gate.
 *
 * @param time the feed's time equipment: the automaton's Idle state and outage backoff sleep on its
 *     sleeper, every poll is stamped on its clock (design D20 of
 *     supervise-daemon-loops-and-embed-dashboard)
 * @param idleTiming the Idle interval and jitter, and the backoff bounds and random source the
 *     feed's selection grades against
 * @param wipLimit the WIP limit W (FR6 of add-factory-serve)
 * @param holdLine the renderer of a provider hold's facts over the operator's zone, which the
 *     daemon's line about a holding provider condition names its reset time through (NFR-O1 of
 *     add-subscription-limit-gate)
 */
public record FeedAssembly(TimeEquipment time, IdleTiming idleTiming, int wipLimit, ProviderHoldLine holdLine) {

    /**
     * Builds the feed automaton over {@code tracker}, claiming as {@code instanceId}.
     *
     * @param dirtyNotifier woken on a feed-state transition (FR1 of add-serve-observability, design
     *     D4); {@link DirtyNotifier#NOOP} absent a writer
     * @param conditions the daemon's conditions the feed's {@link FeedCycle} consults and advances
     *     every cycle (FR14, NFR-R3 of add-base-ref-resolution; D19 of add-sandbox-base-image) — the
     *     SAME set a slot's git decorations signal
     * @param providerConditions the provider conditions the feed's hold question lists once per
     *     cycle (FR7, NFR-P1 of add-subscription-limit-gate), over the startup law and the factory's
     *     accounts
     */
    public FeedAutomaton feedAutomaton(
            Tracker tracker,
            InstanceId instanceId,
            SlotLedger slotLedger,
            SlotRunner slotRunner,
            DirtyNotifier dirtyNotifier,
            DaemonConditions conditions,
            ProviderConditions providerConditions) {
        // NFR-R3: the outage backoff reuses the Idle state's jittered interval, not a separate policy.
        // FR4: the retry's edge logging and the finished-decline latch measure on the feed's own
        //     clock (FR18 of supervise-daemon-loops-and-embed-dashboard): one time source per feed.
        var outageRetry = new FeedOutageRetry(
                time.sleeper(), idleTiming::jittered, RepeatSuppressor.withDefaultRollUp(time.clock()));
        var resilience = new FeedResilience(
                outageRetry,
                new FinishedDecline(RepeatSuppressor.withDefaultRollUp(time.clock())),
                conditions,
                providerConditions,
                // NFR-O1 of add-subscription-limit-gate: the hold's edges, on the feed's own clock.
                new ProviderHoldLog(RepeatSuppressor.withDefaultRollUp(time.clock()), new ProviderHoldTexts(holdLine)));
        var cycle = new FeedCycle(
                new FeedTracker(tracker, instanceId),
                slotLedger,
                slotRunner,
                idleTiming.selection(wipLimit),
                new FeedStateLogger(),
                resilience);
        // FR5: a construction-time idle baseline, so a snapshot before step() reads a coherent view.
        var viewTracker = new FeedViewTracker(FeedState.IDLE_EMPTY, time.clock().instant(), wipLimit, dirtyNotifier);
        return new FeedAutomaton(slotLedger, time, idleTiming, wipLimit, cycle, viewTracker);
    }
}
