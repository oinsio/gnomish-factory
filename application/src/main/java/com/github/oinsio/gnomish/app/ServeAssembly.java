package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.FactoryProperties;
import com.github.oinsio.gnomish.ServeProperties;
import com.github.oinsio.gnomish.app.condition.DeclaredExecutors;
import com.github.oinsio.gnomish.app.condition.ProviderConditions;
import com.github.oinsio.gnomish.app.port.git.BaseRefGit;
import com.github.oinsio.gnomish.app.port.git.TaskGit;
import com.github.oinsio.gnomish.app.port.run.ProviderHoldLine;
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource;
import com.github.oinsio.gnomish.app.port.tracker.InstanceId;
import com.github.oinsio.gnomish.app.port.tracker.Tracker;
import com.github.oinsio.gnomish.app.port.tracker.TrackerHealthTracker;
import com.github.oinsio.gnomish.app.project.RegisteredClone;
import com.github.oinsio.gnomish.app.sandboxlifecycle.BoxOwnership;
import com.github.oinsio.gnomish.app.sandboxlifecycle.ObservedSandboxLifecyclePass;
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepTickListener;
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepTickLog;
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdictListener;
import com.github.oinsio.gnomish.app.serve.DaemonConditions;
import com.github.oinsio.gnomish.app.serve.DaemonLoops;
import com.github.oinsio.gnomish.app.serve.DeliveredBranchPass;
import com.github.oinsio.gnomish.app.serve.DirtyNotifier;
import com.github.oinsio.gnomish.app.serve.FeedAssembly;
import com.github.oinsio.gnomish.app.serve.FeedAutomaton;
import com.github.oinsio.gnomish.app.serve.ForwardingDirtyNotifier;
import com.github.oinsio.gnomish.app.serve.IdleTiming;
import com.github.oinsio.gnomish.app.serve.PreconditionRecheck;
import com.github.oinsio.gnomish.app.serve.RealProcessTreeKiller;
import com.github.oinsio.gnomish.app.serve.RemoteOutageGates;
import com.github.oinsio.gnomish.app.serve.RemoteOutageLedgerSink;
import com.github.oinsio.gnomish.app.serve.SandboxLifecyclePass;
import com.github.oinsio.gnomish.app.serve.SandboxLifecycleTick;
import com.github.oinsio.gnomish.app.serve.ServeShutdown;
import com.github.oinsio.gnomish.app.serve.SlotLedger;
import com.github.oinsio.gnomish.app.serve.TakeSlotRunner;
import com.github.oinsio.gnomish.app.serve.WorktreeJanitor;
import com.github.oinsio.gnomish.app.take.TaskSummaryAssembler;
import com.github.oinsio.gnomish.domain.engine.time.TimeEquipment;
import com.github.oinsio.gnomish.serveobservability.SweepVital;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Objects;
import java.util.Random;
import org.springframework.beans.factory.ObjectProvider;

/**
 * The leaf builders {@link ServeRuntimeAssembly} composes into the {@code serve} daemon runtime,
 * over the daemon's fixed equipment — the factory and serve properties and the time equipment —
 * which every builder that reads it takes from these fields rather than as a parameter per call
 * (design D7 of collapse-composition-roots, Fowler's <em>Combine Functions into Class</em>). Each
 * builder takes only its per-call job, and a builder fed from the {@link BoundTracker} takes
 * exactly the members it uses. Split from {@link ServeRuntimeAssembly} so the specs can drive each
 * builder in isolation. The registered clone and the configured instance name meet here: the
 * observability builder computes the serve directory from the two (D1 of add-project-registry), and
 * the janitor sweeps the clone's own worktree folder (D2 of add-project-registry).
 *
 * <p>Implements FR2, FR11, FR13, D9 of add-factory-serve; D7 of collapse-composition-roots; FR9,
 * FR10, NFR-R2 of add-project-registry; FR18, FR22 of supervise-daemon-loops-and-embed-dashboard.
 */
final class ServeAssembly {

    private final FactoryProperties factoryProperties;
    private final ServeProperties serveProperties;
    private final TimeEquipment time;
    private final ObjectProvider<RegisteredClone> resolvedClone;
    private final ProviderHoldLine holdLine;

    /**
     * The time equipment is the composition root's one (design D17, D20 of
     * supervise-daemon-loops-and-embed-dashboard): the feed, the worktree janitor and the sweep tick
     * wait on its sleeper, and they, the slot ledger, the tracker-health decorator and the remote
     * outage gate read its clock, as do the snapshot writer and ledger — no builder here constructs a sleeper of its own; the clone (D9 of
     * add-project-registry) is read lazily: its bean exists once a project resolved; the hold line
     * renders the feed's provider-hold line in the operator's zone (NFR-O1 of add-subscription-limit-gate).
     */
    ServeAssembly(
            FactoryProperties factoryProperties,
            ServeProperties serveProperties,
            TimeEquipment time,
            ObjectProvider<RegisteredClone> resolvedClone,
            ProviderHoldLine holdLine) {
        this.factoryProperties = factoryProperties;
        this.serveProperties = serveProperties;
        this.time = time;
        this.resolvedClone = resolvedClone;
        this.holdLine = holdLine;
    }

    /** FR8, D12 of add-serve-observability: the health decorator every downstream caller shares. */
    TrackerHealthTracker trackerHealth(Tracker liveTracker) {
        return new TrackerHealthTracker(liveTracker, time.clock());
    }

    /** FR13: the one slot ledger the feed, the slot runner and the janitor share. */
    SlotLedger slotLedger(int effectiveSlots, DirtyNotifier dirtyNotifier) {
        return new SlotLedger(effectiveSlots, time.clock(), dirtyNotifier);
    }

    /**
     * FR14, NFR-R3 of add-base-ref-resolution; D19 of add-sandbox-base-image: the daemon's one set of
     * conditions, which the slots' git decorations signal and the feed consults; {@code onTransition} and {@code ledgerSink} are the snapshot and ledger hooks, and
     * {@code rechecks} the startup checks the precondition conditions probe with.
     */
    DaemonConditions daemonConditions(
            BaseRefGit baseRefs,
            Path cloneDir,
            DirtyNotifier onTransition,
            RemoteOutageLedgerSink ledgerSink,
            PreconditionRecheck rechecks) {
        return RemoteOutageGates.forServe(
                baseRefs, cloneDir, serveProperties, time.clock(), onTransition, ledgerSink, rechecks);
    }

    /**
     * FR1, FR4, FR7, FR9, FR12 of add-serve-observability: the snapshot writer and ledger, in the
     * registered project's {@code serve/<instance>} directory (FR10 of add-project-registry). The
     * snapshot and ledger stamp from this assembly's own clock, the one the {@code sources} were
     * built on (FR21 of supervise-daemon-loops-and-embed-dashboard) — no caller hands a second one.
     */
    ObservabilityWiring observability(
            InstanceId instanceId,
            ForwardingDirtyNotifier dirtyNotifier,
            SnapshotSources sources,
            TaskSummaryAssembler summaries) {
        Path serveDir = resolvedClone.getObject().layout().serveDir(factoryProperties.instanceName());
        return ObservabilityAssembly.assemble(
                serveProperties, instanceId, serveDir, dirtyNotifier, time, sources, summaries);
    }

    /**
     * FR13, FR7 (design D4) of add-factory-serve: the daemon's one heartbeat over the served
     * tracker, waking {@code dirtyNotifier} on every state transition — on this assembly's time, so
     * the daemon's runtime holds no second one (task 3.9 of supervise-daemon-loops-and-embed-dashboard).
     */
    TakeHeartbeat heartbeat(BoundTracker served, DirtyNotifier dirtyNotifier) {
        return TakeHeartbeat.forRun(served.tracker(), served.trackerConfig(), time, dirtyNotifier::markDirty);
    }

    /** NFR-O1 of add-serve-sandbox-lifecycle: the sweep tick log, measured against {@code keptReapAge}. */
    SweepTickLog sweepTickLog(Duration keptReapAge) {
        return new SweepTickLog(keptReapAge, time.clock(), SweepVital.MAX_KEPT_INVENTORY);
    }

    /** FR7 of add-subscription-limit-gate: the feed decides before a claim, so it judges by the startup law. */
    FeedAutomaton feedAutomaton(
            BoundTracker served,
            SlotLedger slotLedger,
            TakeSlotRunner slotRunner,
            DirtyNotifier dirtyNotifier,
            DaemonConditions conditions) {
        FactoryProperties.Tracker trackerProperties = factoryProperties.tracker();
        // D7 of add-parameter-count-gate: the feed's collaborators are built by its assembly object,
        // constructed here over the daemon's timing equipment.
        var assembly = new FeedAssembly(
                time,
                new IdleTiming(
                        serveProperties.idlePollInterval(),
                        trackerProperties.abortBackoffBase(),
                        trackerProperties.abortBackoffCap(),
                        new Random()),
                served.trackerConfig().wipLimit(),
                holdLine);
        var providerConditions = new ProviderConditions(
                served.tracker(), served.accounts(), DeclaredExecutors.of(served.definition()), time.clock());
        return assembly.feedAutomaton(
                served.tracker(),
                served.instanceId(),
                slotLedger,
                slotRunner,
                dirtyNotifier,
                conditions,
                providerConditions);
    }

    /**
     * FR11, D9: the SIGTERM shutdown, sharing {@code slotLedger} and the heartbeat's {@code tenure}
     * (captured epochs, claim-loss flag; the book {@code epochs} for a slot not yet beating, D16 of
     * harden-verification-integrity) with the slots, so a flag here reacts at the SAME round-boundary
     * check every claim-loss reaches; stops {@code daemonLoops} before the grace wait (D9 of
     * supervise-daemon-loops-and-embed-dashboard).
     */
    ServeShutdown shutdown(SlotLedger slotLedger, ClaimTenure tenure, ClaimEpochSource epochs, DaemonLoops loops) {
        return new ServeShutdown(
                slotLedger, tenure, epochs, serveProperties.sigtermGrace(), new RealProcessTreeKiller(), loops);
    }

    /**
     * FR14, D10: the janitor over the clone's own worktree folder (FR9, NFR-R2 of
     * add-project-registry), held tasks read fresh from {@code slotLedger}; its branch pass (FR4 of
     * fix-terminal-receipt-convergence) runs on the slot's git and claimless cleanup.
     */
    WorktreeJanitor worktreeJanitor(
            SlotLedger slotLedger, TaskGit git, BoundTracker served, SlotWiring wiring, DaemonConditions conditions) {
        RegisteredClone clone = resolvedClone.getObject();
        var cleanup = ClaimlessDeliveredCleanup.forSlot(wiring, served.tracker());
        var branchPass = new DeliveredBranchPass(
                clone.clonePath(), wiring.git().branches(), cleanup, served.definition(), conditions);
        var disposal = git.worktrees().environmentDisposal(clone);
        return new WorktreeJanitor(
                clone, serveProperties.worktreeAgeThreshold(), disposal, time, slotLedger, branchPass);
    }

    /**
     * FR6, NFR-P1, design D7 of add-serve-sandbox-lifecycle: the sweep-lifecycle tick, its own
     * virtual thread beside the worktree janitor's. {@code sandboxLifecyclePass} is {@link
     * SandboxLifecyclePass#NONE} on a host-only install, so the tick runs but is a no-op.
     *
     * <p>NFR-O1, NFR-O2 of add-serve-sandbox-lifecycle: the daemon — and only the daemon — brackets
     * each pass as an observed tick, so the snapshot's {@code vitals.sweep} and the ledger's sweep
     * lines both come from the same evaluation the scheduler already runs. A host-only install is
     * deliberately left UNobserved: an all-zero vital would report on a subsystem that does not
     * exist on that host.
     */
    SandboxLifecycleTick sandboxLifecycleTick(
            ServeArguments serveArguments,
            SandboxLifecyclePass sandboxLifecyclePass,
            BoxOwnership ownership,
            SweepTickLog sweepTickLog,
            SweepVerdictListener sweepVerdictSink,
            SweepTickListener sweepTickSink) {
        SandboxLifecyclePass observed = Objects.equals(sandboxLifecyclePass, SandboxLifecyclePass.NONE)
                ? sandboxLifecyclePass
                : new ObservedSandboxLifecyclePass(sandboxLifecyclePass, sweepTickLog, sweepVerdictSink, sweepTickSink);
        return new SandboxLifecycleTick(
                observed, ownership, serveArguments.dir(), serveProperties.sandboxSweepInterval(), time);
    }
}
