package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.git.TaskIdSanitizer;
import com.github.oinsio.gnomish.app.port.git.LocalTaskBranch;
import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import com.github.oinsio.gnomish.domain.engine.TaskRun;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import org.jspecify.annotations.Nullable;

/**
 * The execution-mode-independent view of a resumed task branch: everything {@link
 * TakeDispositionResume}'s routing table decides on, and nothing else. Host mode's {@link
 * ResumeBootstrap} adds a materialized worktree and base commit; container mode's {@link
 * ContainerResumeBootstrap} adds a {@link com.github.oinsio.gnomish.app.port.run.SandboxRunSupport}
 * bundle — neither belongs to the routing decision, so neither appears here (design D8 of
 * add-serve-sandbox-lifecycle).
 *
 * <p>This interface is what lets ONE routing table serve both modes. Before it, each mode carried
 * its own mirrored table and they drifted: the container copy never grew the {@code Completed}
 * deferred-finish branch its host twin had.
 *
 * <p>Implements FR1 of add-serve-sandbox-lifecycle; FR9, D3 of add-tracker-port; FR14 of
 * model-task-run-aggregate.
 */
public sealed interface ResumedBranch permits ResumeBootstrap, ContainerResumeBootstrap {

    /** The tracker's original (un-sanitized) taskId, as supplied to {@code take <ref>}. */
    String taskId();

    /** The resumed task's identity, description and decisions, read from {@code task.json}. */
    TaskContext context();

    /**
     * The task's recorded outcome at the DTO level, or {@code null} when the last visit ended
     * without recording one (process death).
     */
    @Nullable
    RecordedOutcome outcome();

    /** The last escalation report, or {@code null} when the task was never escalated. */
    @Nullable
    EscalationReport lastEscalation();

    /**
     * The task's local branch, as the adoption owner answered it at bootstrap — a fresh task's
     * included (design D10, D11 of fix-terminal-receipt-convergence); the value a writer's entry
     * ({@link DeliveredCleanup#cleanUp}) is handed, never rebuilt from the task id.
     */
    LocalTaskBranch branch();

    /** The task branch's short name, e.g. {@code gnomish/PROJ-1}, derived from {@link #branch()}. */
    default String branchName() {
        return TaskIdSanitizer.branchName(branch().taskId());
    }

    /**
     * {@code true} when the branch's recorded terminal park still has an unconfirmed tracker write
     * (FR10, D10 of add-claim-heartbeat) — the marker distinguishing an orphaned park to reconcile
     * from a settled one to resume normally.
     */
    boolean trackerWritePending();

    /**
     * The task run this branch and {@code state} hold together, built by the run's own constructor
     * over this view's accessors and no rule (design D17 of model-task-run-aggregate).
     *
     * @param state the progress the branch's {@code state.json} records; never null
     * @return the task run; never null
     */
    default TaskRun run(TaskState state) {
        return new TaskRun(context(), state, outcome(), lastEscalation(), trackerWritePending());
    }
}
