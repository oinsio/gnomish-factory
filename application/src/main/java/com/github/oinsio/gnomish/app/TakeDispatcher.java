package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.FactoryProperties;
import com.github.oinsio.gnomish.app.condition.DeclaredExecutors;
import com.github.oinsio.gnomish.app.condition.ProviderConditions;
import com.github.oinsio.gnomish.app.port.tracker.TaskRef;
import com.github.oinsio.gnomish.app.take.FeedSelection;
import com.github.oinsio.gnomish.app.take.TakeResult;
import com.github.oinsio.gnomish.domain.pipeline.TrackerConfig;
import com.github.oinsio.gnomish.status.AnchorLog;
import com.github.oinsio.gnomish.status.TaskSummary;
import com.github.oinsio.gnomish.status.WallTime;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;

/**
 * The explicit-mode and bare-auto dispatch of one {@code gnomish take} invocation, extracted from
 * {@link TakeCommand} for file size. Holds the per-invocation-invariant collaborators — among them
 * the invocation's one {@link SlotWiring}, shared by explicit, bare and batch mode as the heartbeat
 * inside it already is (D2 of introduce-slot-wiring); each dispatch method takes only the
 * run-specific values — the {@link BoundTracker} {@link TakeCommand#run} bound, which it uses whole
 * (design D8 of collapse-composition-roots), and derives its {@link RunOrder} from. It holds no
 * clock of its own: "now" for the takeover facts and the bare-mode backoff is the wiring's one
 * time, {@link SlotWiring#time()} (task 3.9 of supervise-daemon-loops-and-embed-dashboard).
 *
 * <p>Implements FR9, FR10, D8, D15, D16 of add-tracker-port; FR4 of introduce-slot-wiring.
 */
record TakeDispatcher(
        SlotWiring wiring,
        FactoryProperties factoryProperties,
        RefResolution refs,
        TakeoverConfirmation takeoverConfirmation) {

    TakeResult runExplicit(TakeArguments takeArguments, String rawRef, BoundTracker bound) {
        return runOneRef(takeArguments, rawRef, bound, takeoverConfirmation);
    }

    /**
     * The per-ref disposition body shared by {@link #runExplicit} (this invocation's own {@link
     * #takeoverConfirmation}) and batch (always {@link TakeoverConfirmation#UNAVAILABLE} — FR4).
     *
     * <p>Implements FR9 of add-tracker-port; FR3, FR4 of add-factory-serve.
     */
    TakeResult runOneRef(
            TakeArguments takeArguments, String rawRef, BoundTracker bound, TakeoverConfirmation confirmation) {
        TrackerConfig trackerConfig = bound.trackerConfig();
        // NFR-O1: the canonical ref is known as soon as short-ref expansion resolves it, before
        // fetchTask/dispose ever run — so every explicit-mode disposition outcome, including a
        // refusal (AwaitingHuman/Working/Finished/Gone in TakeDisposition, none of which reach any
        // deeper resume/fresh-claim MDC-setting code), is logged under the correct taskId.
        TaskRef ref = refs.resolveRef(rawRef, trackerConfig);
        MDC.put(wiring.taskIdMdcKey(), ref.id());
        // FR9, design D8: a full canonical id naming a repo the adapter cannot reconcile to the
        // configured binding (GitHub: neither the configured repo nor a rename predecessor of it)
        // is refused here — before fetchTask ever touches the foreign repo — as exit 15 (Skipped),
        // never silently acted on. Adapters whose refs carry no repo binding return empty.
        Optional<String> foreignRefusal = refs.refuseForeignRef(bound.factory(), trackerConfig, ref);
        if (foreignRefusal.isPresent()) {
            return new TakeResult.Skipped(UntrustedText.factory(foreignRefusal.get()));
        }
        // The one take order built before its claim — TakeDisposition claims or takes over
        // afterwards, so it cannot go through TakeClaimAndWork#workClaimed, the owner of every
        // already-claimed order (FR6 of collapse-composition-roots) — and the explicit-mode place
        // a TakeArguments becomes a run order.
        var run = new RunOrder(
                takeArguments.dir(), takeArguments.base(), bound.definition(), takeArguments.discardWork());
        var order = new TakeOrder(run, bound.tracker().fetchTask(ref), bound.tracker(), bound.instanceId());
        var disposition = new TakeDisposition(wiring, takeArguments.takeover(), confirmation);
        long startedNanos = System.nanoTime();
        TakeResult result = disposition.dispose(order);
        summarize(ref.id(), result, startedNanos);
        return result;
    }

    TakeResult runBare(TakeArguments takeArguments, BoundTracker bound) {
        FactoryProperties.Tracker trackerProperties = factoryProperties.tracker();
        var bareAuto = new TakeBareAuto(
                wiring,
                new FeedSelection(
                        trackerProperties.abortBackoffBase(),
                        trackerProperties.abortBackoffCap(),
                        bound.trackerConfig().wipLimit(),
                        new Random()),
                // FR7, FR9 of add-subscription-limit-gate: the bound tracker's conditions, judged
                // against the startup law and the factory's accounts on the run's one clock.
                new ProviderConditions(
                        bound.tracker(),
                        bound.accounts(),
                        DeclaredExecutors.of(bound.definition()),
                        wiring.time().clock()));
        // The bare-mode place a TakeArguments becomes a run order (D1 of introduce-take-order). The
        // parser refuses --base on bare take, and a bare take has always salvaged — --discard-work
        // is not passed on here, exactly as before this order existed.
        var run = new RunOrder(takeArguments.dir(), null, bound.definition(), false);
        long startedNanos = System.nanoTime();
        BareTakeResult bare = bareAuto.run(run, bound.tracker(), bound.instanceId());
        // A bare take learns which task it worked only at its claim; the claimed ref comes back as a
        // value beside the result, never through the logging context (D3 of
        // fix-untruthful-operator-reports, as amended). A run that claimed nothing has no summary.
        emit(bare.summary(wiring.summaries(), WallTime.since(startedNanos)));
        return bare.result();
    }

    /**
     * FR3, design D3 of harden-logging-observability: {@code take}'s end of the canonical task
     * summary, emitted from the same assembler and rendered by the same renderer a {@code serve}
     * slot uses — the point of "one summary form for all modes" is that a {@code take} log and a
     * {@code serve} log read alike.
     *
     * <p>Emitted here, at the outermost point that still holds the task's {@code taskId} MDC, so
     * the summary really is the last line of a grep by that id. Results describing a run that
     * never happened — an empty queue, a declined or foreign ref — assemble to no summary.
     *
     * <p>Wall time comes from {@link System#nanoTime()} rather than this record's {@link InstantSource}: a
     * duration must not be affected by a wall-clock adjustment landing mid-run.
     *
     * <p>The pickup's baseline and escalation report come from the wiring's pickup holder, through
     * {@link SlotWiring#summaries()} (design D3 of fix-untruthful-operator-reports).
     */
    private void summarize(String taskId, TakeResult result, long startedNanos) {
        emit(wiring.summaries().assemble(taskId, result, WallTime.since(startedNanos)));
    }

    private static void emit(@Nullable TaskSummary summary) {
        if (summary != null) {
            AnchorLog.taskSummary(summary);
        }
    }

    /**
     * Batch mode ({@code take <ref> <ref> ...}, two or more refs), validated by {@link
     * TakeArgumentsParser}: delegates to {@link TakeBatch#dispatch} for the scheduler-driven
     * per-ref disposition matrix (see its Javadoc for the full contract).
     *
     * <p>Implements FR3, FR4, D6 of add-factory-serve.
     *
     * @param slots the concurrency limit N (design D3's {@code factory.serve.slots}); positive
     * @throws InterruptedException if interrupted while waiting for a free slot or an in-flight ref
     */
    List<TakeBatchOutcome> runBatch(TakeArguments takeArguments, BoundTracker bound, int slots)
            throws InterruptedException {
        return TakeBatch.dispatch(this, takeArguments, bound, slots);
    }
}
