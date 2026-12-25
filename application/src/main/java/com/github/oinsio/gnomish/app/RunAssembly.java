package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.condition.ConditionWiring;
import com.github.oinsio.gnomish.app.console.DialogConsole;
import com.github.oinsio.gnomish.app.port.LifecycleEvents;
import com.github.oinsio.gnomish.app.port.git.HostGitRounds;
import com.github.oinsio.gnomish.app.port.git.RunRound;
import com.github.oinsio.gnomish.app.port.pipeline.BoundTaskTier;
import com.github.oinsio.gnomish.app.port.pipeline.PipelineSource;
import com.github.oinsio.gnomish.app.port.run.SandboxRunPieces;
import com.github.oinsio.gnomish.app.take.AdvisoryNote;
import com.github.oinsio.gnomish.domain.engine.EnginePorts;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.domain.engine.port.AttemptPersistence;
import com.github.oinsio.gnomish.domain.engine.port.EngineEventListener;
import com.github.oinsio.gnomish.domain.engine.port.Workspace;
import com.github.oinsio.gnomish.domain.engine.time.TimeEquipment;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/**
 * Builds one run's collaborators once its {@link TaskContext} and initial {@link TaskState} are
 * known: the outcome loop, the {@link EnginePorts} the engine drives, and the shared status
 * snapshot. Every run path — in-place, git, container, and each {@code take} slot — goes through
 * this one seam, so which executor, judge, check runner and console a run actually gets is settled
 * in a single place.
 *
 * <p>An {@code application}-owned port (FR12b, design D12 of split-into-modules). The realization
 * is a composition class: it names the CLI and console adapters, the check runners, the pipeline
 * law reader and the external-check client factory, which is why it belongs in {@code bootstrap}
 * by D3's by-role rule. Holding it directly is what kept every runner and {@code take} step —
 * genuine use cases — bound to the composition root; the use cases hold this interface instead.
 *
 * <p>Instances are values: {@link #withExtraListener} and {@link #withSandbox} return a modified
 * copy rather than mutating, so the shared assembly a {@code serve} instance reuses across slots is
 * never disturbed by one slot's per-run enrichment.
 *
 * <p>The assembly is also where a task's law is read from the binding it runs under (design D14
 * of add-base-ref-resolution): {@link #assemble} opens the law at the binding to freeze it, and
 * {@link #bindTaskTier} reads the task tier of the definition from the same binding first, through
 * the {@link PipelineSource} the invocation attached with {@link #withPipelineSource} — the very
 * source the startup definition was loaded from, so the two reads share one registry of validators
 * and providers by construction.
 *
 * <p>Implements FR12b of split-into-modules; FR7, FR10, D6, D10 of add-agent-executor; D10 of
 * add-manual-run; FR7 of add-git-workflow; FR1, FR11 of add-claim-heartbeat; FR13 of
 * add-base-ref-resolution.
 */
public interface RunAssembly {

    /**
     * Builds the per-run outcome loop and engine ports for one invocation.
     *
     * @param order the run order: the clone, the base and the pipeline the run advances through
     *     — whole, as every caller holds one
     *     (design D4 of introduce-take-order); on a take, the order already re-bound to the task's
     *     own law (D6 of the same change); never null
     * @param context the task's identity and human decisions; never null
     * @param initialState the state the first engine call resumes from; never null
     * @param attemptPersistence the realization rounds commit through — supplied per call, not
     *     fixed at construction (design D8 of add-git-workflow): in-place mode passes the shared
     *     in-memory store, git mode a fresh worktree-rooted one, container mode the sandboxed one
     * @param credentialEnvVarsToScrub the active tracker adapter's declared credential env-var
     *     names (D17, NFR-S1 of add-tracker-port), combined with the operator's configured
     *     passthrough into the run's child-environment allowlist; empty for a plain {@code run}
     * @param law the law the run is frozen from, described by {@link #describe}: its binding — the
     *     law commit wherever a ref was resolved, the working tree in the in-place mode and a manual
     *     {@code run} without {@code --base}; never the gnome's per-task worktree, so a running task
     *     cannot rewrite its own instructions or acceptance criteria (D14, FR19 of add-sandbox-core;
     *     D12 of add-base-ref-resolution); the binding also names the repository the external-check
     *     pin guard reads its repository-relative pin paths from, which in the in-place mode may not
     *     be a repository at all, so a check that declares pin paths degrades fail-closed — and the
     *     describe versions the engine pins and compares (FR13 of define-executor-contract)
     * @return the outcome loop and the ports it drives; never null
     */
    Run assemble(
            RunOrder order,
            TaskContext context,
            TaskState initialState,
            AttemptPersistence attemptPersistence,
            List<String> credentialEnvVarsToScrub,
            DescribedLaw law);

    /**
     * The describe preflight of one run (design D5 of define-executor-contract, as revised
     * 2026-10-31): once the task's execution environment is live and before the engine, {@code
     * describe} runs for every {@code program} executor the order's definition declares, in {@code
     * medium}, and the answers are checked against the law. A law declaring no executor is
     * described without an environment. Every failure is the task's — the caller parks the task as
     * it does for an invalid law ({@link TaskTierLaw}), or fails a manual run as an invalid law
     * fails it. Writes nothing durable and logs nothing; the caller's park is the one line.
     *
     * <p>Implements FR4, FR13, UX1 of define-executor-contract.
     *
     * @param order the run order whose definition declares the executors; never null
     * @param medium the task's live execution environment; never null
     * @param credentialEnvVarsToScrub as for {@link #assemble}: the names the child environment
     *     withholds; never null
     * @param law the run's opened law ({@link #openLaw}), carried into the described law; a box
     *     the preflight makes live is sealed with it; the describe answers are cached per run by each
     *     program's declared argv, not by this law; never null
     * @return the described law, or every located error; never null
     */
    LawDescription describe(
            RunOrder order, DescribeMedium medium, List<String> credentialEnvVarsToScrub, OpenedLaw law);

    /**
     * The run's output console for the resume paths that print before any {@link #assemble} call
     * (design D9, task 4.7 of add-git-workflow): a restated question, a stop render, a completed
     * task's summary. Output only — a resume never reads its operator (design D4 of
     * make-run-headless).
     *
     * @return a console over the same {@code ConsoleIO} {@link #assemble} wires its own to; never
     *     null
     */
    DialogConsole dialogConsole();

    /**
     * The run's time equipment — the composition root's one {@link TimeEquipment} (design D17, D20
     * of supervise-daemon-loops-and-embed-dashboard), for the resume paths that stamp a decision
     * before any {@link #assemble} call, the same way {@link #dialogConsole} serves their output.
     *
     * <p>Implements FR18, FR22 of supervise-daemon-loops-and-embed-dashboard.
     *
     * @return the equipment every run this assembly builds reads "now" from and waits on; never null
     */
    TimeEquipment timeEquipment();

    /**
     * The host workspace a run of this assembly works in at {@code root} — the task worktree of a
     * git-mode run, a {@code take} run and a host resume. The assembly opens it through the {@link
     * com.github.oinsio.gnomish.app.port.workspace.WorkspaceFactory} the composition root supplied,
     * so no use case constructs a workspace adapter itself (finding F119, design D12 of
     * tighten-spec-contract). A container run never calls this: its workspace comes with the
     * sandbox support.
     *
     * <p>Implements FR13 of tighten-spec-contract.
     *
     * @param root the directory the run works in; must already exist
     * @return the workspace over {@code root}; never null
     * @throws IllegalArgumentException if {@code root} is not an existing directory
     */
    Workspace workspaceAt(Path root);

    /**
     * Returns a copy of this assembly that also fans every engine event into {@code listener} (task
     * 6.1, FR1 of add-claim-heartbeat): a {@code take} run adds its per-run heartbeat progress
     * without disturbing the shared assembly the manual run reuses.
     *
     * @param listener the additional listener to join the run's composite; never null
     * @return a new assembly identical but for the added listener; never null
     */
    RunAssembly withExtraListener(EngineEventListener listener);

    /**
     * Returns a copy of this assembly whose runs execute in container mode through {@code pieces}:
     * executor rounds each in a box created for the round, snapshot-closed, judge votes in fresh boxes,
     * command checks per their freshness knob, builtin checks against the attempt commit, external
     * checks behind the delivery precondition. Host runs never call this and are untouched (G4,
     * D20 of add-sandbox-core).
     *
     * @param pieces the sandboxed-run bundle; never null
     * @return a new assembly identical but for the sandbox pieces; never null
     */
    RunAssembly withSandbox(SandboxRunPieces pieces);

    /**
     * Returns a copy of this assembly whose host executor rounds and stage chain are decorated by
     * {@code decoration} over {@code run}'s cell (FR1, FR3, design D3 of wire-host-mid-round-push;
     * design D22 of migrate-verify-to-executor-contract): git-mode host control flows attach the
     * mid-round push and the snapshot of a completed round this way, in-place mode never calls it,
     * and a run in container mode ignores it — the sandbox rounds win by construction. The
     * decoration is a value, not a flag: the composition root builds it, so no git-adapter
     * knowledge enters this layer.
     *
     * @param decoration the host-git decoration the composition root built; never null
     * @param run the run's round identity, the cell the run's persistence reads too; never null
     * @return a new assembly identical but for the decoration; never null
     */
    RunAssembly withHostGitPush(HostGitRounds decoration, RunRound run);

    /**
     * Returns a copy of this assembly whose runs apply an arbiter's decision as the event "arbiter
     * decided" through {@code events} (FR5, design D7, D12 of add-decision-arbiter; D17, D23 of
     * model-task-run-aggregate), then announce it through {@code note} (FR8, D9): the claimed
     * task's advisory note on {@code take}, {@link AdvisoryNote#NONE} on a {@code run}, which has
     * no tracker. Every run on a task branch attaches the repository its outcome is recorded
     * through; the in-place run attaches the task run it keeps in memory. An assembly that attached
     * none refuses a decision ({@link DecisionLog#unattached()}).
     *
     * @param events the lifecycle port of the run's medium; never null
     * @param note the announcement of a recorded decision; never null
     * @return a new assembly identical but for the attached decision log; never null
     */
    RunAssembly withDecisionLog(LifecycleEvents events, AdvisoryNote note);

    /**
     * Returns a copy of this assembly whose runs read their task tier through {@code
     * pipelineSource} (FR13, design D14 of add-base-ref-resolution): {@code take} and {@code
     * serve} attach the source their startup definition came from, once per invocation, exactly
     * where they attach the heartbeat listener.
     *
     * @param pipelineSource where a task's law is read from by binding; never null
     * @return a new assembly identical but for the attached source; never null
     */
    RunAssembly withPipelineSource(PipelineSource pipelineSource);

    /**
     * Returns a copy of this assembly whose runs build their round port from {@code wiring}, over the
     * law each run is bound to (design D18 of add-subscription-limit-gate): {@code take} and {@code
     * serve} attach their binding where they attach the pipeline source; {@code run} attaches none.
     *
     * @param wiring the invocation's condition wiring; never null
     * @return a new assembly identical but for the condition wiring; never null
     */
    RunAssembly withConditionWiring(ConditionWiring wiring);

    /**
     * Reads the task tier of the law {@code binding} names — the definition that governs one task,
     * or every located problem that keeps it from loading — through the attached {@link
     * PipelineSource}. Only the task tier: the trusted tier was bound at startup and is never
     * re-read on a claim (D15), which this method makes structural rather than promised.
     *
     * @param binding which repository and revision the task's law is read from; never null
     * @return the task tier and its law commit; never null
     * @throws IOException if the law cannot be read at all — an I/O fault, never a validation
     *     problem
     * @throws IllegalStateException if no source was attached — a wiring fault, never a per-task
     *     condition
     */
    BoundTaskTier bindTaskTier(LawBinding binding) throws IOException;

    /**
     * Opens one run's law, once, where the run's binding is first known (design D8 as amended
     * 2026-12-04 of harden-verification-integrity; D12 of add-base-ref-resolution): the binding peeled
     * exactly once, the source its files are read through, and the run's environment law, which reads
     * the law tree once at the run's first seal. Every later consumer of the run's law — the describe
     * preflight, the engine assembly, every operation that may create a box, a manual tier's branch
     * start point — takes the value returned here; nothing opens the law again.
     *
     * @param binding which repository and tree the run's law is bound to; never null
     * @return the opened law; never null — its law commit is {@code null} where a working-tree
     *     binding's root resolves no checkout at all
     * @throws UsageException when the binding names a revision or a ref that resolves to no commit
     * @throws com.github.oinsio.gnomish.gitobjects.GitObjectsException when git could not read the ref
     *     the binding names
     */
    OpenedLaw openLaw(LawBinding binding);
}
