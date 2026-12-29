package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.git.LocalTaskBranch;
import com.github.oinsio.gnomish.app.port.git.PendingVerification;
import com.github.oinsio.gnomish.app.port.git.TaskRecord;
import com.github.oinsio.gnomish.app.port.run.SandboxRunSupport;
import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.domain.engine.TaskOutcome;
import com.github.oinsio.gnomish.domain.engine.TaskRun;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The per-outcome resume flows of {@link ContainerResumeRunner} — {@code null} (interrupted
 * visit), {@code escalated}, {@code paused}, and {@code completed}. Extracted from {@link
 * ContainerResumeRunner} for file size; the behavior is unchanged, drawing every collaborator from
 * the passed-in runner exactly as {@code ContainerResumeRunner.run} did.
 *
 * <p>Kept in sync with {@link GitResumeContinuation}: both implement the same four outcome arms
 * dispatched by {@link ContainerResumeRunner}/{@link GitResumeRunner} — {@code null} salvages the
 * interrupted round's leftovers (or honours {@code --discard-work}) before continuing; both apply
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
 * <p>Implements FR6, FR17, FR21, FR25 of add-sandbox-core; FR3, FR4, FR5 of make-run-headless; FR4,
 * FR7, FR18 of make-checkpoint-gate-durable; FR18 of supervise-daemon-loops-and-embed-dashboard; FR4
 * of fix-terminal-receipt-convergence.
 */
final class ContainerResumeOutcomes {

    private ContainerResumeOutcomes() {}

    /**
     * Outcome {@code null}: an interrupted visit. The box is prepared by {@link
     * ContainerResumePreparation#prepare} — the one preparation {@code take} shares (FR18 of
     * make-checkpoint-gate-durable): a pending snapshot is re-verified rather than salvaged over,
     * {@code --discard-work} disposes whatever survives, otherwise the kept boxes' leftovers are
     * salvaged through a helper and a first box created from the branch — then the run is driven through {@link ContainerTerminalDrive}.
     */
    static void resumeFromRecordedPosition(
            ContainerResumeRunner runner,
            SandboxRunSupport support,
            RunOrder order,
            TaskRecord taskJson,
            TaskState state) {
        PendingVerification pending = ContainerResumePreparation.prepare(
                support,
                order.discardWork(),
                state.position(),
                taskJson.context().taskId());
        ContainerTerminalDrive.run(
                runner.assembly,
                support,
                order,
                taskJson.context(),
                state,
                runner.assembly.openLaw(
                        ManualResumeLawBinding.of(order.cloneDir(), taskJson.pin(), taskJson.baseCommit())),
                pending);
    }

    /**
     * Outcome {@code escalated}: its return applied through {@link EscalationResume#resume} with the
     * operator's {@code --decision} (design D2, D7 of make-run-headless; D17 of
     * model-task-run-aggregate), the decision committed factory-side over bare objects before any
     * environment materializes (FR25, D19 of add-sandbox-core) so the first box carries it from the
     * start; no decision lands the resumed commit instead (FR4; FR7 of make-checkpoint-gate-durable).
     * The kept box is
     * settled after that commit, by {@link ContainerResumePreparation#prepare} from the state the
     * continuation runs from, and before the first round (design D20 of model-task-run-aggregate): a
     * write that refuses leaves it as it was.
     *
     * @throws DecisionRequiredException when the run answers the bare return of a question {@code
     *     StillAsked}: the question is restated, nothing is written, no box is touched (FR4 of
     *     make-run-headless; D20 of model-task-run-aggregate)
     */
    static void resumeEscalated(
            ContainerResumeRunner runner,
            SandboxRunSupport support,
            RunOrder order,
            TaskRecord taskJson,
            TaskState state,
            @Nullable String decision) {
        EscalationReport report = taskJson.lastEscalation();
        if (report == null) {
            throw new InternalErrorException("task \"" + taskJson.context().taskId()
                    + "\" has outcome \"escalated\" but no lastEscalation recorded in task.json — cannot resume");
        }
        var escalated = new TaskOutcome.Escalated(state, taskJson.context(), report);

        var console = runner.assembly.dialogConsole();
        var resumption = new EscalationResume(
                        console, runner.assembly.timeEquipment().clock(), returnPath(order, taskJson))
                .resume(support.taskRepository(), escalated, decision, order.definition());
        PendingVerification pending = ContainerResumePreparation.prepare(
                support,
                order.discardWork(),
                resumption.state().position(),
                taskJson.context().taskId());
        ContainerTerminalDrive.run(
                runner.assembly,
                support,
                order,
                resumption.context(),
                resumption.state(),
                runner.assembly.openLaw(
                        ManualResumeLawBinding.of(order.cloneDir(), taskJson.pin(), taskJson.baseCommit())),
                pending);
    }

    /**
     * A gate (any outcome) or outcome {@code paused}: the resume is the approval, and nothing is printed
     * (FR5 of make-run-headless). A {@code --decision} is recorded by the same commit, and its signal,
     * when it gives one, decides where the task goes (FR10, FR11 of add-signal-transitions). The
     * approval commit lands factory-side first, then the kept box is settled by {@link ContainerResumePreparation#prepare}
     * from the approved state — removed with no salvage past the pipeline's end (design D20 of
     * model-task-run-aggregate) — and the engine continues from the approved state on a box created
     * from the tip (FR4, design D2 of make-checkpoint-gate-durable). At a gate the law cannot open
     * nothing lands: the engine ends the run as the mismatch, and the output says that the decision was
     * not recorded (FR15 of add-signal-transitions, {@link PauseContinuation}).
     *
     * @param decision the operator's {@code --decision}, or {@code null} when none was given
     * @throws GateReplyRefusedException when the decision's signal line gives no signal; nothing was
     *     written, and no box was touched
     */
    static void resumePaused(
            ContainerResumeRunner runner,
            SandboxRunSupport support,
            RunOrder order,
            TaskRecord taskJson,
            TaskState state,
            @Nullable String decision) {
        PauseContinuation pause = CheckpointApproval.continuePause(
                support.taskRepository(),
                taskJson.run(state),
                order.definition(),
                Optional.ofNullable(decision)
                        .map(text -> GateReply.fromOperator(
                                text, runner.assembly.timeEquipment().clock().instant())));
        TaskRun run = pause.run();
        pause.drive(runner.assembly.dialogConsole(), () -> {
            PendingVerification pending = ContainerResumePreparation.prepare(
                    support,
                    order.discardWork(),
                    run.state().position(),
                    taskJson.context().taskId());
            ContainerTerminalDrive.run(
                    runner.assembly,
                    support,
                    order,
                    run.context(),
                    run.state(),
                    runner.assembly.openLaw(
                            ManualResumeLawBinding.of(order.cloneDir(), taskJson.pin(), taskJson.baseCommit())),
                    pending);
        });
    }

    /**
     * Outcome {@code completed}: a tip still carrying its envelope gets the cleanup commit over bare
     * objects and the box disposal through {@code cleanup} — no tracker, so the recorded completion
     * is the whole settlement — then the same final status summary as the host path, no engine run.
     */
    static void reportCompleted(
            ContainerResumeRunner runner,
            DeliveredCleanup cleanup,
            RunOrder order,
            LocalTaskBranch branch,
            TaskRecord taskJson,
            TaskState state) {
        cleanup.cleanUp(order.cloneDir(), branch);
        CompletedResume.print(runner.assembly, order.definition(), taskJson.context(), state);
    }

    /** Where this task resumes from: the {@code --dir} clone and the task id (FR1 of make-run-headless). */
    private static TerminalOutcomeRender.ReturnPath returnPath(RunOrder order, TaskRecord taskJson) {
        return new TerminalOutcomeRender.ReturnPath(
                order.cloneDir(), taskJson.context().taskId());
    }
}
