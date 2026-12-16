package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.lease.InstanceHeartbeat;
import com.github.oinsio.gnomish.app.port.git.TaskGit;
import com.github.oinsio.gnomish.app.port.tracker.TrackerHealthTracker;
import com.github.oinsio.gnomish.app.sandboxlifecycle.BoxOwnership;
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepTickLog;
import com.github.oinsio.gnomish.app.serve.DaemonConditions;
import com.github.oinsio.gnomish.app.serve.DaemonLoops;
import com.github.oinsio.gnomish.app.serve.FeedAutomaton;
import com.github.oinsio.gnomish.app.serve.ForwardingDirtyNotifier;
import com.github.oinsio.gnomish.app.serve.ForwardingRemoteOutageLedgerSink;
import com.github.oinsio.gnomish.app.serve.ForwardingRoundLedgerListener;
import com.github.oinsio.gnomish.app.serve.PreconditionRecheck;
import com.github.oinsio.gnomish.app.serve.RemoteOutageGates;
import com.github.oinsio.gnomish.app.serve.SandboxLifecyclePass;
import com.github.oinsio.gnomish.app.serve.SandboxLifecycleTick;
import com.github.oinsio.gnomish.app.serve.ServeShutdown;
import com.github.oinsio.gnomish.app.serve.SlotLedger;
import com.github.oinsio.gnomish.app.serve.TakeSlotRunner;
import com.github.oinsio.gnomish.app.serve.WorktreeJanitor;
import com.github.oinsio.gnomish.sandbox.SandboxProperties;

/**
 * Orchestrates the whole {@code serve} daemon runtime once the tracker is live, over the leaf
 * builders {@link ServeAssembly} holds. An assembly object (design D7 of collapse-composition-roots):
 * built once by the composition root with the command's fixed equipment and held by {@link
 * ServeCommand}, whose {@link #assemble} takes only the per-invocation job. It carries no decision
 * of its own, so it has no spec of its own; {@code ServeRuntimeWiringSpec} and {@code
 * ServeShutdownWiringSpec} drive it end to end.
 *
 * <p>Implements FR13 of add-factory-serve. Implements FR1, FR4, FR7, FR8, FR9, FR12, D12 of
 * add-serve-observability. Implements FR8 of collapse-composition-roots. Implements FR9, FR10 of
 * add-project-registry: neither the serve directory nor the janitor's worktree folder is relayed
 * through here — both come from the registered clone {@link ServeAssembly} reads. Implements FR18
 * of supervise-daemon-loops-and-embed-dashboard: it holds no time of its own — the heartbeat and the
 * sweep tick log are built by {@link ServeAssembly} on the daemon's one time equipment, and the slot
 * runs on its wiring's (task 3.9). Implements FR9, FR10 of supervise-daemon-loops-and-embed-dashboard:
 * the embedded page comes from {@link ServeDashboard}, which holds the board reader's role
 * interface — no secrets seam reaches this assembly.
 */
final class ServeRuntimeAssembly {

    private final SlotWiringFactory slotWiringFactory;
    private final ServeAssembly builders;
    private final TaskGit git;
    private final SandboxLifecyclePass sandboxLifecyclePass;
    private final SandboxProperties sandboxProperties;
    private final ServeDashboard serveDashboard;

    /**
     * @param slotWiringFactory builds the daemon's one slot wiring, the equipment {@code serve}
     *     shares with {@code take} (design D9 of collapse-composition-roots)
     * @param builders the leaf builders over the daemon's properties and its one time equipment
     * @param git the task-git port, decorated here with the remote-outage gate
     * @param sandboxLifecyclePass the sweep-lifecycle evaluation seam; {@link SandboxLifecyclePass#NONE}
     *     on a host-only install
     * @param sandboxProperties supplies the sandbox reap age the sweep vital is measured against —
     *     the installation's one settings bean, the same the sweep-lifecycle pass is built from
     * @param serveDashboard builds the embedded page over a board reader from the bound law, or
     *     nothing when the switch is off (FR9, FR10 of supervise-daemon-loops-and-embed-dashboard);
     *     the decision is its own, so this assembly stays straight-line
     */
    ServeRuntimeAssembly(
            SlotWiringFactory slotWiringFactory,
            ServeAssembly builders,
            TaskGit git,
            SandboxLifecyclePass sandboxLifecyclePass,
            SandboxProperties sandboxProperties,
            ServeDashboard serveDashboard) {
        this.slotWiringFactory = slotWiringFactory;
        this.builders = builders;
        this.git = git;
        this.sandboxLifecyclePass = sandboxLifecyclePass;
        this.sandboxProperties = sandboxProperties;
        this.serveDashboard = serveDashboard;
    }

    /**
     * Wraps the bound tracker in a {@link TrackerHealthTracker} (FR8, D12) and derives the bound
     * tracker every downstream caller works with over it (design D8, amendment b, of
     * collapse-composition-roots), builds the one {@link TakeHeartbeat} whose {@code ClaimBeat}/{@code
     * ClaimLossFlag} every slot shares (FR13), then the {@link SlotLedger}, {@link TakeSlotRunner},
     * {@link FeedAutomaton}, {@link WorktreeJanitor}, the {@link ObservabilityWiring}, the {@link
     * SandboxLifecycleTick}, then the {@link DaemonLoops} over the three serve-lifetime loops and the
     * {@link ServeShutdown} that stops them, and attaches the ledger writer to the slot runner.
     */
    ServeRuntime assemble(
            ServeArguments serveArguments, BoundTracker bound, int effectiveSlots, PreconditionRecheck rechecks) {
        // FR8, D12: shared by every downstream caller (heartbeat, slot runner, feed automaton) — the
        // raw tracker reaches nothing below this line.
        TrackerHealthTracker trackerHealth = builders.trackerHealth(bound.tracker());
        BoundTracker served = bound.withTracker(trackerHealth);

        // FR1: stand-in bound to SnapshotWriter::markDirty by the writer ObservabilityAssembly
        // builds; built before the heartbeat so its state trigger (FR7) wakes it too.
        ForwardingDirtyNotifier dirtyNotifier = new ForwardingDirtyNotifier();

        // FR13: joins the assembly before TakeSlotRunner is built (reused for the daemon's lifetime).
        // FR7 (design D4): the heartbeat's state transitions wake the same writer.
        TakeHeartbeat heartbeat = builders.heartbeat(served, dirtyNotifier);

        SlotLedger slotLedger = builders.slotLedger(effectiveSlots, dirtyNotifier);
        // FR14, NFR-R3 of add-base-ref-resolution (task 7.3): ONE set of daemon conditions (D19 of
        // add-sandbox-base-image) shared by the slots' git decorations (which open the remote) and the feed automaton
        // (which consults it before every claim) — a fresh daemon starts closed (FR14).
        // FR14, NFR-O1, NFR-O3 of add-base-ref-resolution (task 7.4): the gate is built before
        // ObservabilityAssembly constructs the ledger appender its remoteOutage line needs, so the
        // ledger sink is a forwarding stand-in — same construction-order cycle ForwardingDirtyNotifier
        // already breaks for the snapshot writer, bound below once ObservabilityAssembly returns.
        ForwardingRemoteOutageLedgerSink remoteOutageLedgerSink = new ForwardingRemoteOutageLedgerSink();
        DaemonConditions conditions = builders.daemonConditions(
                git.baseRefs(), serveArguments.dir(), dirtyNotifier, remoteOutageLedgerSink, rechecks);
        // The serve side's one slot wiring (design "Where a SlotWiring is built" of
        // introduce-slot-wiring; built by the factory of design D9 of collapse-composition-roots):
        // built once per daemon, as soon as the heartbeat and the gate exist, and shared by every
        // slot through the one slot runner. Its git is the gate-signaling one (D6): the decoration
        // is this root's decision, not the slot's.
        // NFR-O2, UX3 of define-executor-contract: every slot's engine fans into the roundOutcome
        // ledger writer, which ObservabilityAssembly builds later — the same cycle, the same stand-in.
        ForwardingRoundLedgerListener roundLedger = new ForwardingRoundLedgerListener();
        var wiring = slotWiringFactory.slotWiring(
                served, RemoteOutageGates.signaling(git, conditions), heartbeat, roundLedger);
        // FR13: the one slot runner every slot shares, over the daemon's one wiring — so the
        // heartbeat's ClaimBeat/ClaimLossFlag in its tenure are shared by every slot.
        // D19 of add-sandbox-base-image: the slot reports a typed precondition refusal to the same set.
        TakeSlotRunner slotRunner = new TakeSlotRunner(
                wiring,
                serveArguments.slotRunOrder(served.definition()),
                served.tracker(),
                served.instanceId(),
                conditions);
        FeedAutomaton automaton = builders.feedAutomaton(served, slotLedger, slotRunner, dirtyNotifier, conditions);
        WorktreeJanitor worktreeJanitor = builders.worktreeJanitor(slotLedger, git, served, wiring, conditions);
        // NFR-O1 of add-serve-sandbox-lifecycle: built before the observability wiring, which reads
        // it for `vitals.sweep`, and before the tick, which writes it — the log, not the tick
        // thread, is what the two share, so neither construction waits on the other. The reap
        // threshold every kept environment's remaining margin is measured against comes from the
        // SAME SandboxProperties the sweep policy itself was built from, so the dashboard's
        // time-to-reap can never disagree with the reaper's own decision.
        SweepTickLog sweepTickLog = builders.sweepTickLog(sandboxProperties.keptReapAge());
        // FR1, FR4, FR7, FR9, FR12 of add-serve-observability (task 5.1, task 2.5).
        ObservabilityWiring observability = builders.observability(
                served.instanceId(),
                dirtyNotifier,
                new SnapshotSources(
                        automaton,
                        slotLedger,
                        effectiveSlots,
                        heartbeat.progress(),
                        trackerHealth,
                        (InstanceHeartbeat) heartbeat.instance(),
                        heartbeat.standingReaper(),
                        worktreeJanitor,
                        sweepTickLog,
                        conditions),
                // FR5 of fix-untruthful-operator-reports: the taskOutcome line reads the same pickup
                // holder as the slot's summary line, through the daemon's one wiring.
                wiring.summaries());
        // NFR-O1, NFR-O3 of add-base-ref-resolution: only now, with the ledger appender built, can
        // the gate's stand-in ledger sink be rebound to the real remoteOutage write point.
        remoteOutageLedgerSink.bind(observability.remoteOutageLedgerWriter());
        roundLedger.bind(observability.roundOutcomeLedgerWriter());
        SandboxLifecycleTick sandboxLifecycleTick = builders.sandboxLifecycleTick(
                serveArguments,
                sandboxLifecyclePass,
                // FR12, D15 of harden-verification-integrity: ownership derived on every pass, from the
                // daemon's one tenure book, the stamps and a listing the pass makes itself.
                new BoxOwnership(git.epochs(), served.tracker()::listOpen, served::instanceId),
                sweepTickLog,
                observability.sweepLedgerWriter(),
                observability.sweepLedgerWriter());
        slotRunner.attachLedgerWriter(observability.taskOutcomeLedgerWriter());
        // D9 of supervise-daemon-loops-and-embed-dashboard: the three serve-lifetime loops as one
        // group, which the shutdown stops before its grace wait — built last, once the sweep tick
        // (which needs the observability's ledger writers) exists.
        DaemonLoops daemonLoops = new DaemonLoops(heartbeat.standingReaper(), worktreeJanitor, sandboxLifecycleTick);
        ServeShutdown shutdown = builders.shutdown(slotLedger, heartbeat.tenure(), git.epochs(), daemonLoops);
        // FR9, FR10, D11 of supervise-daemon-loops-and-embed-dashboard: the page's board reader is
        // built from the binding as serve made it — never the health-wrapped tracker — so its
        // failures stay out of the daemon's tracker health.
        return new ServeRuntime(
                automaton,
                slotRunner,
                shutdown,
                daemonLoops,
                observability,
                serveDashboard.forRun(serveArguments, bound));
    }
}
