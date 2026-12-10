package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.console.DialogConsole;
import com.github.oinsio.gnomish.domain.engine.Engine;
import com.github.oinsio.gnomish.domain.engine.EnginePorts;
import com.github.oinsio.gnomish.domain.engine.PendingBounds;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.domain.engine.port.AttemptDelivery;
import com.github.oinsio.gnomish.domain.engine.port.AttemptPersistence;
import com.github.oinsio.gnomish.domain.engine.port.EngineEventListener;
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskProbe;
import com.github.oinsio.gnomish.domain.engine.port.VerifyChainEnd;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist;
import com.github.oinsio.gnomish.status.CompositeEngineEventListener;
import com.github.oinsio.gnomish.status.LoggingEventListener;
import com.github.oinsio.gnomish.status.MdcEventListener;
import com.github.oinsio.gnomish.status.StatusEventListener;
import com.github.oinsio.gnomish.status.StatusSnapshotHolder;
import java.util.ArrayList;
import java.util.List;

/**
 * Builds the {@link Run} for one {@link ManualRunAssembly#assemble} call: the console, the event
 * listeners, the child-environment allowlist and the engine ports. Two responsibilities it does
 * not own live beside it — {@link RunLaw} opens and freezes the law and builds its pin-check, and
 * {@link CheckEquipment} builds the run's check ports and derives what the configured check
 * providers contribute — so this class wires, and asks.
 *
 * <p>Implements FR7, FR10, NFR-O1, UX1, D6, D10 of add-agent-executor; D10 of add-manual-run; FR7
 * of add-git-workflow; FR11 of add-claim-heartbeat; FR16, FR26, D14 of add-sandbox-core; FR15 of
 * harden-verification-integrity.
 */
final class RunAssembler {

    private RunAssembler() {}

    /**
     * Builds the per-run {@link RunnerOutcomeLoop} and {@link EnginePorts} for one {@code gnomish
     * run} invocation, drawing every collaborator from {@code assembly}. {@code
     * attemptPersistence} is supplied by the caller, not fixed at construction (design D8 of
     * add-git-workflow): in-place mode passes the shared in-memory bean, git mode a fresh
     * git-backed persistence rooted at the task worktree.
     *
     * @param assembly the assembly whose fields supply every collaborator; never null
     * @param order the run order: the pipeline the run advances through; never null
     * @param context the synthesized task's identity; never null
     * @param initialState the synthesized task's initial state; never null
     * @param attemptPersistence the {@code AttemptPersistence} realization rounds commit through
     * @param credentialEnvVarsToScrub the active tracker adapter's declared credential env-var
     *     names (D17, NFR-S1 of add-tracker-port), combined here with the operator's {@code
     *     factory.sandbox.env-passthrough} into the run's {@link ChildEnvAllowlist} (D6, FR9 of
     *     add-sandbox-core) — a credential name in passthrough is refused at this seam, and the
     *     CLI executor, the agent judge and the command-check runner all compose their child
     *     environments from the resulting positive allowlist, so a credential reaches neither the
     *     gnome nor a command check by construction; empty for plain {@code gnomish run}
     * @param law the described law: its binding, and the describe versions the engine pins and
     *     compares (FR13 of define-executor-contract). The binding says which repository and tree the pipeline law is frozen from at invocation
     *     start (D14, FR19 of add-sandbox-core; D12 of add-base-ref-resolution): git objects at
     *     the law commit wherever a ref was resolved, the working tree of the {@code --dir}
     *     workspace in-place and in a manual {@code run} without {@code --base}. Never the gnome's
     *     per-task worktree, so a running task cannot rewrite its own instructions or acceptance
     *     criteria; and the read is frozen in memory, so a later edit to the same file has no
     *     effect on the running task. The binding's repository is also where the check
     *     pin-check reads its repository-relative pin paths — opened once by {@link RunLaw}
     * @return the outcome loop and the ports it drives; never null
     */
    static Run assemble(
            ManualRunAssembly assembly,
            RunOrder order,
            TaskContext context,
            TaskState initialState,
            AttemptPersistence attemptPersistence,
            List<String> credentialEnvVarsToScrub,
            DescribedLaw law) {
        PipelineDefinition definition = order.definition();
        // The law the run opened once, where its binding was first known; the assembly opens nothing
        // (design D8 as amended 2026-12-04 of harden-verification-integrity).
        var runLaw = RunLaw.of(law.law());
        var frozen = runLaw.freeze(definition);
        var holder = new StatusSnapshotHolder(initialState);
        var console = new DialogConsole(assembly.systemConsoleIO);

        List<EngineEventListener> listeners = new ArrayList<>(
                List.of(new StatusEventListener(holder), new MdcEventListener(), new LoggingEventListener()));
        if (assembly.extraListener != null) {
            // Task 6.1 of add-claim-heartbeat: the take run's HeartbeatProgress observes the same
            // event stream so each beat carries a live stage/attempt line. Null on every other path.
            listeners.add(assembly.extraListener);
        }
        // The run's layered child-environment allowlist (D6, FR9 of add-sandbox-core): operator
        // passthrough plus the declared credential names — the tracker's, and the built-ins' (each SCM
        // built-in's token name, each http check's own credential) — validated here, before any dialog, so a
        // credential name in passthrough fails the run at assembly time. Its values come through
        // the secrets port the check equipment holds (NFR-S3 of tighten-spec-contract).
        var childEnv = assembly.checks.childEnv(
                assembly.sandboxProperties.envPassthrough(), definition, credentialEnvVarsToScrub);
        var listener = new CompositeEngineEventListener(listeners);
        var sandbox = assembly.sandbox;
        var runContext = RunCheckRunContext.of(context, holder);
        var stageRounds = ExecutorAdapterSelector.stageRounds(
                assembly, childEnv, frozen, law, definition, runContext, runLaw.pinCheck());
        var ports = new EnginePorts(
                // FR1, FR2 of migrate-verify-to-executor-contract: one port for stage and check
                // rounds, a check round routed to the check dispatch behind the pin decorator.
                stageRounds.port(),
                listener,
                attemptPersistence,
                assembly.time,
                sandbox == null ? AttemptDelivery.assumedDelivered() : sandbox.attemptDelivery(),
                // FR13 of define-executor-contract: what the describe preflight obtained for this law.
                law.executors(),
                // FR14, FR21 of define-executor-contract: the identity of the rounds that executor's
                // source opens — its cell in a branch mode, the in-place identity otherwise.
                stageRounds.identity(),
                // FR10 of extract-agent-round-runner (D11): the factory's own pending interval and
                // ceiling of a pending transform round; no law key sets them.
                PendingBounds.DEFAULTS,
                // D11 of harden-verification-integrity: the end of each verify chain reaches the
                // same check source the command checks acquire from, which disposes the attempt's
                // verification box; host checks hold nothing across a chain.
                sandbox == null ? VerifyChainEnd.unscoped() : sandbox.checkEnvironments(),
                // FR15, D17 as amended 2026-12-04 of harden-verification-integrity: the probe the
                // failed-round gate asks — the run's runtime's, none for a host run.
                sandbox == null ? RuntimeDiskProbe.noRuntime() : sandbox.diskProbe(),
                // FR7, D2 of add-decision-arbiter: the arbiter consult over the same registry.
                stageRounds.consults(),
                // FR8, D18 of add-subscription-limit-gate: the round port, built per run over the law
                // the run was bound to at its claim — the task's own — from the invocation's binding.
                assembly.conditions.gateFor(definition));

        var loop = new RunnerOutcomeLoop(new Engine(), console, assembly.errorConsole);
        return new Run(loop, ports);
    }
}
