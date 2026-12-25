package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.FactoryProperties;
import com.github.oinsio.gnomish.app.condition.ConditionWiring;
import com.github.oinsio.gnomish.app.console.DialogConsole;
import com.github.oinsio.gnomish.app.console.SystemConsoleIO;
import com.github.oinsio.gnomish.app.port.LifecycleEvents;
import com.github.oinsio.gnomish.app.port.console.ConsoleIO;
import com.github.oinsio.gnomish.app.port.git.HostGitRounds;
import com.github.oinsio.gnomish.app.port.git.RunRound;
import com.github.oinsio.gnomish.app.port.pipeline.BoundTaskTier;
import com.github.oinsio.gnomish.app.port.pipeline.PipelineSource;
import com.github.oinsio.gnomish.app.port.run.SandboxRunPieces;
import com.github.oinsio.gnomish.app.port.workspace.WorkspaceFactory;
import com.github.oinsio.gnomish.app.take.AdvisoryNote;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.domain.engine.port.AttemptPersistence;
import com.github.oinsio.gnomish.domain.engine.port.EngineEventListener;
import com.github.oinsio.gnomish.domain.engine.port.Workspace;
import com.github.oinsio.gnomish.domain.engine.time.TimeEquipment;
import com.github.oinsio.gnomish.sandbox.SandboxProperties;
import com.github.oinsio.gnomish.status.CompositeEngineEventListener;
import com.github.oinsio.gnomish.status.PickupHolder;
import com.github.oinsio.gnomish.status.SummaryAccumulatorListener;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * Holds the per-run collaborators {@link ManualRunRunner} needs once a {@link TaskContext} and
 * initial {@link TaskState} are known: the shared {@link DialogConsole} inputs, the {@link
 * CheckEquipment}, and the pipeline/sandbox properties (design D10). The actual port/console assembly is
 * delegated to {@link RunAssembler}, extracted for file size. Exactly one {@link
 * com.github.oinsio.gnomish.status.StatusSnapshotHolder} and one {@link DialogConsole} are built
 * per {@link #assemble} call (design D1); the one {@link
 * com.github.oinsio.gnomish.domain.engine.port.StageExecutor} port — stage rounds and every check
 * round, a judge's included — is bound to the run's execution medium by {@link
 * ExecutorAdapterSelector}.
 * <p>An optional {@code extraListener} (default {@code null}) joins the run's {@link
 * EngineEventListener} composite (task 6.1 of add-claim-heartbeat): the {@code take} run enriches its
 * shared assembly via {@link #withExtraListener} to register its {@code HeartbeatProgress}; the plain
 * manual-run and git paths keep the {@code null} default and are unaffected.
 * <p>The single realization of the {@link RunAssembly} port (task 4.4 of split-into-modules):
 * every adapter this class and {@link RunAssembler} name — the check runners, the console I/O, the
 * pipeline law reader, the external-check client factory — stops here, and the runners and {@code
 * take} steps above it see the port alone. Its constructors stay package-private, so building one
 * remains the composition root's privilege.
 * <p>Implements FR7, FR10, NFR-O1, UX1, D6, D10 of add-agent-executor; D10 of add-manual-run; FR7
 * of add-git-workflow; FR1, FR11 of add-claim-heartbeat; FR1, M2 of add-factory-serve.
 */
// A final class, not a record: PIT's Gregor engine RUN_ERRORs (crashes its minion JVM) when mutating
// a record here — the JVMTI RedefineClasses restriction on record classes (hcoles/pitest#1285),
// test-independent, not a real coverage gap. This is a stateful assembly holder, never compared or
// hashed, so as a plain class its methods mutate and are killed normally by
// ManualRunAssemblyWiringSpec (M5).
// Null-marked explicitly (JSpecify): this module carries no package-info, and the application
// module's one does not reach this source root, so without the class-level marker every override
// here reads as unannotated against its null-marked port.
@NullMarked
public final class ManualRunAssembly implements RunAssembly {

    final SystemConsoleIO systemConsoleIO;
    /**
     * The console owner bound to standard error (FR5, FR6 of harden-untrusted-text-sinks): the
     * terminal error paths write through this one rather than the dialog console, and which
     * stream that is stays a decision of the composition root.
     */
    final ConsoleIO errorConsole;

    final CheckEquipment checks;
    // The composition root's one time equipment (design D20 of
    // supervise-daemon-loops-and-embed-dashboard): the engine's environment ports and every
    // instant a run stamps.
    final TimeEquipment time;
    final FactoryProperties factoryProperties;
    final SandboxProperties sandboxProperties;
    final @Nullable EngineEventListener extraListener;
    final @Nullable SandboxRunPieces sandbox;
    // NONE by default (design D3 of wire-host-mid-round-push): the in-place run carries no
    // decoration and no run cell; a git-mode host run attaches both together (design D22 of
    // migrate-verify-to-executor-contract), so the selector decorates exactly when hostRun is set.
    final HostGitRounds hostGitPush;
    final @Nullable RunRound hostRun;
    // Attached per invocation by take/serve (FR13 of add-base-ref-resolution); a manual run never
    // reads a task tier by binding, so it stays unattached and bindTaskTier is never reached.
    final @Nullable PipelineSource pipelineSource;
    // Attached by every run (FR5, FR8, D7, D9 of add-decision-arbiter; D23 of model-task-run-aggregate):
    // the lifecycle port an arbiter's decision is applied through, and its advisory note. A run on a task
    // branch attaches its repository, the in-place run its task run in memory; null while none is
    // attached, and the consult then refuses a decision (DecisionLog.unattached()).
    final @Nullable DecisionLog decisionLog;
    // NONE by default (design D18 of add-subscription-limit-gate): `run` consults no condition; take and
    // serve attach their binding, from which each run's round port is built over the task's own law.
    final ConditionWiring conditions;
    // The composition root's host workspace realization (finding F119, design D12 of
    // tighten-spec-contract): every host run path opens its worktree through workspaceAt.
    final WorkspaceFactory workspaces;
    // Attached by withRunSummary (design D3 of fix-untruthful-operator-reports): the process's one
    // pickup holder, which the run-summary copy's listener composite fans into and its drive clears
    // at the start of every manual run. Null on the plain assembly take and serve receive: their
    // pickups start at the claim, through the slot wiring's own reference to the same holder.
    final @Nullable PickupHolder runPickups;

    /**
     * The dominant construction: no extra engine listener, no sandbox pieces, no host-git
     * decoration and no pipeline source (the plain manual-run and git paths); every wither below
     * derives its copy from one of these.
     */
    ManualRunAssembly(
            SystemConsoleIO systemConsoleIO,
            ConsoleIO errorConsole,
            CheckEquipment checks,
            TimeEquipment time,
            FactoryProperties factoryProperties,
            SandboxProperties sandboxProperties,
            WorkspaceFactory workspaces) {
        this.systemConsoleIO = systemConsoleIO;
        this.errorConsole = errorConsole;
        this.checks = checks;
        this.time = time;
        this.factoryProperties = factoryProperties;
        this.sandboxProperties = sandboxProperties;
        this.workspaces = workspaces;
        this.extraListener = null;
        this.sandbox = null;
        this.hostGitPush = HostGitRounds.NONE;
        this.hostRun = null;
        this.pipelineSource = null;
        this.decisionLog = null;
        this.conditions = ConditionWiring.NONE;
        this.runPickups = null;
    }

    /** Copy construction: {@code base}'s collaborators and pickup holder carried over, the optional seams {@code seams}'. */
    private ManualRunAssembly(ManualRunAssembly base, ManualRunSeams seams) {
        this(base, seams, base.runPickups);
    }

    /** Copy construction with the run's pickup holder attached (see {@link #withRunSummary}). */
    private ManualRunAssembly(ManualRunAssembly base, ManualRunSeams seams, @Nullable PickupHolder runPickups) {
        this.systemConsoleIO = base.systemConsoleIO;
        this.errorConsole = base.errorConsole;
        this.checks = base.checks;
        this.time = base.time;
        this.factoryProperties = base.factoryProperties;
        this.sandboxProperties = base.sandboxProperties;
        this.workspaces = base.workspaces;
        this.extraListener = seams.extraListener;
        this.sandbox = seams.sandbox;
        this.hostGitPush = seams.hostGitPush;
        this.hostRun = seams.hostRun;
        this.pipelineSource = seams.pipelineSource;
        this.decisionLog = seams.decisionLog;
        this.conditions = seams.conditions;
        this.runPickups = runPickups;
    }

    /**
     * Returns a copy of this assembly that also fans every engine event into {@code listener} (task
     * 6.1, FR1 of add-claim-heartbeat): the {@code take} run calls this once per invocation to add its
     * per-run {@code HeartbeatProgress} without disturbing the shared assembly the manual-run reuses.
     * @param listener the additional listener to join the run's composite; never null
     * @return a new assembly identical but for the added listener; never null
     */
    @Override
    public ManualRunAssembly withExtraListener(EngineEventListener listener) {
        return new ManualRunAssembly(
                this,
                new ManualRunSeams(listener, sandbox, hostGitPush, hostRun, pipelineSource, decisionLog, conditions));
    }

    /**
     * Returns the copy every manual path runs on — in-place, git, container, and both resumes —
     * which also carries the process's {@link PickupHolder} and a {@link SummaryAccumulatorListener}
     * reading it (FR3, design D3 of harden-logging-observability; D3 of
     * fix-untruthful-operator-reports), the holder first in the composite. A manual run has no
     * terminal {@code TakeResult} to map, so the engine's own run bookend is where its summary
     * comes from, which is one seam rather than five entry points each remembering. The
     * tracker-driven subcommands ({@code take}, {@code serve}) get the plain assembly: they emit
     * the canonical summary from their terminal result, and a run-level listener doing it too
     * would state the same outcome twice.
     *
     * <p>The one place that derivation is spelled: {@link
     * ManualRunConfiguration#runSummaryAssembly} builds it once, and both holders of a manual-run
     * copy ({@link ManualRunConfiguration#manualRunners}, {@link
     * ManualRunConfiguration#manualRunDrive}) receive that bean.
     *
     * @param pickups the process's one pickup holder; never null
     * @return a new assembly identical but for the added listeners and the attached holder; never
     *     null
     */
    ManualRunAssembly withRunSummary(PickupHolder pickups) {
        return new ManualRunAssembly(
                this,
                new ManualRunSeams(
                        new CompositeEngineEventListener(List.of(pickups, new SummaryAccumulatorListener(pickups))),
                        sandbox,
                        hostGitPush,
                        hostRun,
                        pipelineSource,
                        decisionLog,
                        conditions),
                pickups);
    }

    /**
     * Starts the pickup of a manual run of {@code taskId} (design D3 of
     * fix-untruthful-operator-reports; glossary "Pickup": the start of {@code run}): the attached
     * holder drops what an earlier run of the same task left in this process. Called by {@link
     * ManualRunDrive} before any engine run of the invocation can start. Unattached is a wiring
     * fault of the invocation, not a per-task condition, so it refuses loudly, as {@link
     * #bindTaskTier} does.
     *
     * @param taskId the engine task id of the run; never null
     */
    void pickupStarted(String taskId) {
        if (runPickups == null) {
            throw new IllegalStateException("no PickupHolder attached to this assembly: every manual run"
                    + " drives the run-summary copy, which withRunSummary built");
        }
        runPickups.pickupStarted(taskId);
    }

    /**
     * Returns a copy of this assembly whose runs execute in container mode through {@code
     * pieces} (the integration pass of add-sandbox-core): the CLI executor rounds run in the
     * box created for each round, snapshot-closed, judge checks in a fresh box per request, command checks per
     * their freshness knob, builtin checks against the attempt commit, and external checks
     * behind the delivery precondition. Host runs keep the {@code null} default and are
     * untouched (G4, D20).
     *
     * @param pieces the sandboxed-run adapter bundle; never null
     * @return a new assembly identical but for the sandbox pieces; never null
     */
    @Override
    public ManualRunAssembly withSandbox(SandboxRunPieces pieces) {
        return new ManualRunAssembly(
                this,
                new ManualRunSeams(
                        extraListener, pieces, hostGitPush, hostRun, pipelineSource, decisionLog, conditions));
    }

    /**
     * Returns a copy of this assembly whose host executor rounds and host stage chain are decorated
     * by {@code decoration} over {@code run}'s cell (FR1, FR3, design D3 of wire-host-mid-round-push;
     * design D22 of migrate-verify-to-executor-contract) — the git-mode host control flows attach
     * the composition root's decoration and their run's round identity here; see {@link
     * RunAssembly#withHostGitPush}. {@link ExecutorAdapterSelector} applies it only on the host
     * branch, so sandbox pieces win by construction.
     *
     * @param decoration the host-git decoration the composition root built; never null
     * @param run the run's round identity; never null
     * @return a new assembly identical but for the decoration and the run; never null
     */
    @Override
    public ManualRunAssembly withHostGitPush(HostGitRounds decoration, RunRound run) {
        return new ManualRunAssembly(
                this,
                new ManualRunSeams(extraListener, sandbox, decoration, run, pipelineSource, decisionLog, conditions));
    }

    /**
     * Returns a copy of this assembly whose runs apply an arbiter's decision through {@code events}
     * and announce it through {@code note} (FR5, FR8, D7, D9 of add-decision-arbiter; D23 of
     * model-task-run-aggregate); see {@link RunAssembly#withDecisionLog}.
     *
     * @param events the lifecycle port of the run's medium; never null
     * @param note the announcement of a recorded decision; never null
     * @return a new assembly identical but for the attached decision log; never null
     */
    @Override
    public ManualRunAssembly withDecisionLog(LifecycleEvents events, AdvisoryNote note) {
        return new ManualRunAssembly(
                this,
                new ManualRunSeams(
                        extraListener,
                        sandbox,
                        hostGitPush,
                        hostRun,
                        pipelineSource,
                        new DecisionLog(events, note),
                        conditions));
    }

    /**
     * Returns a copy of this assembly whose runs read their task tier through {@code source}
     * (FR13, design D14 of add-base-ref-resolution); see {@link RunAssembly#withPipelineSource}.
     *
     * @param source where a task's law is read from by binding; never null
     * @return a new assembly identical but for the attached source; never null
     */
    @Override
    public ManualRunAssembly withPipelineSource(PipelineSource source) {
        return new ManualRunAssembly(
                this,
                new ManualRunSeams(extraListener, sandbox, hostGitPush, hostRun, source, decisionLog, conditions));
    }

    /**
     * Returns a copy of this assembly whose runs build their round port from {@code wiring} over the
     * law each run is bound to (design D18 of add-subscription-limit-gate); see {@link
     * RunAssembly#withConditionWiring}.
     *
     * @param wiring the invocation's condition wiring; never null
     * @return a new assembly identical but for the condition wiring; never null
     */
    @Override
    public ManualRunAssembly withConditionWiring(ConditionWiring wiring) {
        return new ManualRunAssembly(
                this,
                new ManualRunSeams(extraListener, sandbox, hostGitPush, hostRun, pipelineSource, decisionLog, wiring));
    }

    /**
     * Reads one task's tier of the law through the attached source; see {@link
     * RunAssembly#bindTaskTier}. Unattached is a wiring fault of the invocation, not a per-task
     * condition, so it refuses loudly instead of reading anything.
     */
    @Override
    public BoundTaskTier bindTaskTier(LawBinding lawBinding) throws IOException {
        if (pipelineSource == null) {
            throw new IllegalStateException(
                    "no PipelineSource attached to this assembly: take and serve attach the one their"
                            + " startup definition came from before any task tier is read");
        }
        return pipelineSource.bindTaskTier(lawBinding);
    }

    /**
     * Opens one run's law; see {@link RunAssembly#openLaw}. The one production call of {@link
     * RunLaw#open} (design D8 as amended 2026-12-04 of harden-verification-integrity), so a manual
     * tier's branch start point, the sealed law tree and the frozen law are of one opening by
     * construction (FR15, D12 of add-base-ref-resolution).
     */
    @Override
    public OpenedLaw openLaw(LawBinding lawBinding) {
        return RunLaw.open(lawBinding);
    }

    /**
     * Builds the per-run {@link RunnerOutcomeLoop} and {@link com.github.oinsio.gnomish.domain.engine.EnginePorts}
     * for one {@code gnomish run} invocation. Delegated to {@link RunAssembler} for file size; see
     * its javadoc for the full parameter contract (FR7, FR10, NFR-O1, UX1, D6, D10 of
     * add-agent-executor; D10 of add-manual-run; FR7 of add-git-workflow; FR11 of
     * add-claim-heartbeat; D14 of add-sandbox-core).
     */
    @Override
    public Run assemble(
            RunOrder order,
            TaskContext context,
            TaskState initialState,
            AttemptPersistence attemptPersistence,
            List<String> credentialEnvVarsToScrub,
            DescribedLaw law) {
        return RunAssembler.assemble(
                this, order, context, initialState, attemptPersistence, credentialEnvVarsToScrub, law);
    }

    /** The describe preflight of one run; delegated to {@link RunDescribe}, its one owner. */
    @Override
    public LawDescription describe(
            RunOrder order, DescribeMedium medium, List<String> credentialEnvVarsToScrub, OpenedLaw law) {
        return RunDescribe.describe(this, order, medium, credentialEnvVarsToScrub, law);
    }

    /**
     * The resume paths' output console (design D9, task 4.7 of add-git-workflow): the same
     * {@code ConsoleIO} {@link #assemble} wires its own console over, with no read side (design D4
     * of make-run-headless).
     *
     * @return a fresh {@link DialogConsole} over the run's console I/O
     */
    @Override
    public DialogConsole dialogConsole() {
        return new DialogConsole(systemConsoleIO);
    }

    /**
     * The composition root's one time equipment, the same instance every run this assembly builds
     * reads (FR18, FR22 of supervise-daemon-loops-and-embed-dashboard).
     */
    @Override
    public TimeEquipment timeEquipment() {
        return time;
    }

    /** Opens the host workspace through the root's {@link WorkspaceFactory} (finding F119). */
    @Override
    public Workspace workspaceAt(Path root) {
        return workspaces.at(root);
    }
}
