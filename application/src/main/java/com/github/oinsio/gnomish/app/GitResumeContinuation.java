package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.console.DialogConsole;
import com.github.oinsio.gnomish.app.port.git.PendingVerification;
import com.github.oinsio.gnomish.app.port.git.RunRound;
import com.github.oinsio.gnomish.app.port.git.TaskGit;
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore;
import com.github.oinsio.gnomish.app.take.AdvisoryNote;
import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import com.github.oinsio.gnomish.domain.engine.TaskOutcome;
import com.github.oinsio.gnomish.domain.engine.TaskRun;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The four outcome-driven continuation paths {@link GitResumeRunner#run} switches on: {@link
 * #resumeFromRecordedPosition}, {@link #resumeEscalated}, {@link #resumePaused}, {@link
 * #reportCompleted}. The three engine-rerunning paths share {@link #runToTerminalBoundary},
 * mirroring {@link GitModeRunner}'s terminal-boundary handling, park arm included (design D8 of
 * make-run-headless).
 *
 * <p>Kept in sync with {@link ContainerResumeOutcomes}: both implement the same four outcome arms
 * dispatched by {@link GitResumeRunner}/{@link ContainerResumeRunner} — {@code null} settles the
 * interrupted round's leftovers through {@link NoSalvageOverVerification} before continuing; both apply
 * the return of the escalation, and land its decision or resumed commit, through {@link
 * EscalationResume#resume}; both open the gate by applying the approval through {@code
 * TaskRepository.apply} (via {@link CheckpointApproval#continuePause}), the {@code --decision} with it as a
 * {@link GateReply} when one was given, before continuing; {@code completed} lands a lost
 * cleanup through {@link DeliveredCleanup}, the owner {@code take} uses, then prints the one
 * {@link CompletedResume} report with no engine run. Every continuing arm but {@code null} lands exactly one
 * lifecycle commit before the engine runs. What differs is what follows that commit: the container
 * arm starts its continuation with {@link ContainerResumePreparation#prepare}, which settles the
 * kept boxes an earlier tenure left after the commit (design D20 of model-task-run-aggregate), where
 * the host arm has its worktree, which is the branch. Adding or re-meaning an arm on one side alone
 * is the divergence this pair guards against (UX2).
 *
 * <p>Implements FR5, FR8, UX2 of add-git-workflow; FR4, FR7 of make-checkpoint-gate-durable; FR18 of
 * supervise-daemon-loops-and-embed-dashboard; FR4 of fix-terminal-receipt-convergence.
 */
final class GitResumeContinuation {

    private final RunAssembly assembly;
    private final TaskGit git;
    private final TaskLifecycleStore taskRepository;
    private final Path cloneDir;
    private final ResumeBootstrap bootstrap;
    private final DeliveredCleanup deliveredCleanup;

    GitResumeContinuation(
            RunAssembly assembly,
            TaskGit git,
            TaskLifecycleStore taskRepository,
            Path cloneDir,
            ResumeBootstrap bootstrap,
            DeliveredCleanup deliveredCleanup) {
        this.assembly = assembly;
        this.git = git;
        this.taskRepository = taskRepository;
        this.cloneDir = cloneDir;
        this.bootstrap = bootstrap;
        this.deliveredCleanup = deliveredCleanup;
    }

    /**
     * Outcome {@code null} ("process died mid-visit"): settles the interrupted round's uncommitted
     * leftovers through {@link NoSalvageOverVerification}, then continues the engine loop from
     * {@code state.json}'s recorded position, with no dialog. Divergence reconciliation already ran
     * in {@link GitResumeRunner#bootstrap}, so anything still dirty is the interrupted round's
     * leftovers. A register naming a snapshot or a pending commit is an interrupted verification:
     * the leftovers are discarded and the owner's answer is handed on, so the round is re-verified
     * without its stage executor (design D22 of migrate-verify-to-executor-contract). Otherwise
     * they are salvage-committed (not a round, never recorded in {@code state.json}), or discarded
     * under {@code --discard-work} so the loop replays the round clean.
     *
     * <p>Implements FR8, FR10 of add-git-workflow; FR19 of migrate-verify-to-executor-contract.
     */
    void resumeFromRecordedPosition(RunOrder order, TaskState finalState) {
        var pending = NoSalvageOverVerification.onHost(
                git.worktrees(), bootstrap.worktreePath(), bootstrap.taskId(), order.discardWork());
        runToTerminalBoundary(order, bootstrap.context(), finalState, pending);
    }

    /**
     * Outcome {@code escalated}: rebuilds the domain {@link TaskOutcome.Escalated} from {@code
     * finalState} and {@link ResumeBootstrap#lastEscalation()} and applies its return through {@link
     * EscalationResume#resume} with the operator's {@code --decision} (design D2, D7 of
     * make-run-headless; D17 of model-task-run-aggregate): the decision commit, or without a decision
     * the resumed commit (FR7 of make-checkpoint-gate-durable), before the engine runs.
     *
     * @throws InternalErrorException if {@code task.json} recorded outcome {@code escalated} with no
     *     {@code lastEscalation} — a state the recorder never produces, so a corrupted branch
     * @throws DecisionRequiredException when the run answers the bare return of a question {@code
     *     StillAsked}: the question is restated, nothing is written, the process exits 10 (FR4 of
     *     make-run-headless)
     *
     * <p>Implements FR5, FR8, UX2 of add-git-workflow; FR3, FR4 of make-run-headless; FR7 of
     * make-checkpoint-gate-durable.
     */
    void resumeEscalated(RunOrder order, TaskState finalState, @Nullable String decision) {
        EscalationReport report = bootstrap.lastEscalation();
        if (report == null) {
            throw new InternalErrorException("task \"" + bootstrap.taskId()
                    + "\" has outcome \"escalated\" but no lastEscalation recorded in task.json — cannot resume");
        }
        var escalated = new TaskOutcome.Escalated(finalState, bootstrap.context(), report);

        DialogConsole console = assembly.dialogConsole();
        var resumption = new EscalationResume(console, assembly.timeEquipment().clock(), returnPath())
                .resume(taskRepository, escalated, decision, order.definition());
        runToTerminalBoundary(order, resumption.context(), resumption.state(), null);
    }

    /**
     * A gate (any outcome) or outcome {@code paused}: a manual checkpoint is not a question, so the
     * resume is the approval, and nothing is printed (FR5 of make-run-headless). A {@code --decision}
     * is recorded by the same commit, and its signal, when it gives one, decides where the task goes
     * (FR10, FR11 of add-signal-transitions). The approval commit lands first, then the engine
     * continues from the applied run, its decisions included (FR4, design D2 of
     * make-checkpoint-gate-durable). At a gate the law cannot open nothing lands: the engine ends the run
     * as the mismatch, and the output says that the decision was not recorded (FR15, {@link
     * PauseContinuation}).
     *
     * <p>Implements FR8, UX2 of add-git-workflow; FR5 of make-run-headless; FR4 of
     * make-checkpoint-gate-durable; FR10, FR11 of add-signal-transitions.
     *
     * @param decision the operator's {@code --decision}, or {@code null} when none was given
     * @throws GateReplyRefusedException when the decision's signal line gives no signal; nothing was
     *     written
     */
    void resumePaused(RunOrder order, TaskState finalState, @Nullable String decision) {
        PauseContinuation pause = CheckpointApproval.continuePause(
                taskRepository,
                bootstrap.run(finalState),
                order.definition(),
                Optional.ofNullable(decision)
                        .map(text -> GateReply.fromOperator(
                                text, assembly.timeEquipment().clock().instant())));
        TaskRun run = pause.run();
        pause.drive(assembly.dialogConsole(), () -> runToTerminalBoundary(order, run.context(), run.state(), null));
    }

    /**
     * Outcome {@code completed}: a lost cleanup lands ({@code run} has no tracker to ask), then the
     * summary prints. Implements FR8, UX2 of add-git-workflow; FR4 of fix-terminal-receipt-convergence.
     */
    void reportCompleted(RunOrder order, TaskState finalState) {
        deliveredCleanup.cleanUp(cloneDir, bootstrap.branch());
        CompletedResume.print(assembly, order.definition(), bootstrap.context(), finalState);
    }

    /**
     * Shared tail for every path that re-runs the engine: assembles a fresh {@link
     * com.github.oinsio.gnomish.domain.engine.port.AttemptPersistence} rooted at the worktree, runs {@link RunnerOutcomeLoop}, then records
     * the new terminal outcome through {@link GitOutcomeRecorder} — {@code Completed} (read back from
     * {@code state.json}), {@code Aborted} (from the caught {@link AbortedException}), or a park
     * (returned by the loop), which then exits 10/11 through {@link RunParkedException} (design D8
     * of make-run-headless). The run's one round cell is built here, beside {@code pending}, before
     * the persistence and the host-git decoration that both read it (design D22 of
     * migrate-verify-to-executor-contract).
     */
    private void runToTerminalBoundary(
            RunOrder order, TaskContext context, TaskState state, @Nullable PendingVerification pending) {
        PipelineDefinition definition = order.definition();
        Path worktree = bootstrap.worktreePath();
        var run = RunRound.of(cloneDir, pending);
        var persistence = git.store().attemptPersistence(worktree, bootstrap.taskId(), run.rounds());
        var workspace = assembly.workspaceAt(worktree);
        var described = ManualRunDescribe.described(
                assembly,
                order,
                new DescribeMedium.Host(worktree),
                assembly.openLaw(ManualResumeLawBinding.of(cloneDir, bootstrap.pin(), bootstrap.baseCommit())));
        var assembled =
                // Git-mode host resume attaches the same mid-round push decoration the fresh
                // run does (FR1, FR3, design D3 of wire-host-mid-round-push).
                assembly.withHostGitPush(git.midRoundPush(), run)
                        .withDecisionLog(taskRepository, AdvisoryNote.NONE)
                        .assemble(order, context, state, persistence, List.of(), described);

        var returnPath = returnPath();
        TaskOutcome outcome;
        try {
            outcome = assembled.loop().run(definition, context, state, workspace, assembled.ports(), returnPath);
        } catch (AbortedException aborted) {
            TaskOutcome.Aborted abortedOutcome = aborted.outcome();
            if (abortedOutcome != null) {
                GitOutcomeRecorder.recordAndCleanUp(
                        git, taskRepository, cloneDir, worktree, bootstrap.taskId(), abortedOutcome);
            }
            throw aborted;
        }

        if (outcome instanceof TaskOutcome.Completed) {
            TaskOutcome.Completed completed = new TaskOutcome.Completed(
                    git.store()
                            .readRecordedState(worktree, bootstrap.taskId())
                            .orElseThrow(() -> AbsentEnvelope.state(bootstrap.taskId(), worktree)),
                    outcome.finalContext());
            GitOutcomeRecorder.recordAndCleanUp(git, taskRepository, cloneDir, worktree, bootstrap.taskId(), completed);
            return;
        }
        // A stop (design D8 of make-run-headless): recorded as a park, worktree kept, exit 10/11.
        GitOutcomeRecorder.recordAndCleanUp(git, taskRepository, cloneDir, worktree, bootstrap.taskId(), outcome);
        throw new RunParkedException(outcome, returnPath);
    }

    /** Where this task resumes from: the {@code --dir} clone and the task id (FR1 of make-run-headless). */
    private TerminalOutcomeRender.ReturnPath returnPath() {
        return new TerminalOutcomeRender.ReturnPath(cloneDir, bootstrap.taskId());
    }
}
