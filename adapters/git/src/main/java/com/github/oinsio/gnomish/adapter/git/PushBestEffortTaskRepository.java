package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.git.TaskIdSanitizer;
import com.github.oinsio.gnomish.app.port.TaskRepository;
import com.github.oinsio.gnomish.app.port.git.BasePin;
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent;
import com.github.oinsio.gnomish.domain.engine.Decision;
import com.github.oinsio.gnomish.domain.engine.Position;
import com.github.oinsio.gnomish.domain.engine.RunChange;
import com.github.oinsio.gnomish.domain.engine.RunCommand;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import com.github.oinsio.gnomish.domain.engine.TaskOutcome;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.domain.engine.TrackerWrite;
import com.github.oinsio.gnomish.gitobjects.ObjectId;
import com.github.oinsio.gnomish.logtext.RepeatSuppressor;
import java.nio.file.Path;
import java.time.InstantSource;

/**
 * Decorates a {@link TaskRepository} with the best-effort push every lifecycle commit owes the
 * remote (design D1 of fix-lifecycle-push) — the lifecycle twin of {@link
 * PushBestEffortAttemptPersistence}, which does the same for round commits. One push per lifecycle
 * operation: the {@code Completed} outcome and the cleanup commit its delegate adds behind it share
 * the single push of the resulting tip.
 *
 * <p>The rule lives here rather than in the repositories or at their call sites: recording stays
 * separate from replication, both git realizations (host worktree and sandboxed bare objects) get
 * it from one place, and push stays the adapter's monopoly — no push machinery ever reaches an
 * application call site or a task environment (NFR-S1). Because the push runs inside the decorated
 * call, a caller that signals a tracker write next necessarily does so after the replication
 * attempt (FR2).
 *
 * <p>Only a delegate write that succeeded is pushed: a throwing lifecycle write propagates
 * untouched and pushes nothing — durability is the recorded branch state.
 *
 * <p>Implements FR1, FR2, FR6, NFR-O1, NFR-R1 of fix-lifecycle-push; FR7 of
 * harden-task-branch-contract; FR1, FR2 of fix-untruthful-operator-reports (a push is labelled by
 * the write's event).
 */
// Not a record: this is a behavior-bearing decorator (the constructor synthesizes the LifecyclePush
// seam from the runner argument rather than passing it through), not immutable data, kept as a plain
// final class for parity with its documented sibling PushBestEffortAttemptPersistence.
public final class PushBestEffortTaskRepository implements TaskRepository {

    private final TaskRepository delegate;
    private final LifecyclePush push;
    private final FirstPush firstPush;
    private final Path cloneDir;

    /**
     * @param delegate the strict repository the lifecycle commit is recorded through; never null
     * @param runner the git subprocess seam the push runs over; never null
     * @param cloneDir the factory clone the push runs from — the branch ref lives in its shared
     *     ref store whether the commit was written through a worktree or as bare objects
     * @param retry the infrastructure budget the first push re-reads origin under; never null
     * @param clock the time source the first push's failure suppressor measures on (FR18 of
     *     supervise-daemon-loops-and-embed-dashboard); never null
     */
    public PushBestEffortTaskRepository(
            TaskRepository delegate,
            GitRunner runner,
            Path cloneDir,
            GitInfrastructureRetry retry,
            InstantSource clock) {
        this.delegate = delegate;
        this.push = new LifecyclePush(runner);
        this.firstPush = new FirstPush(runner, retry, RepeatSuppressor.withDefaultRollUp(clock));
        this.cloneDir = cloneDir;
    }

    /**
     * The one carve-out from best-effort (FR7 of harden-task-branch-contract): the branch's first
     * push retries within a bound and throws on exhaustion, so the take aborts before any round
     * runs rather than working on a branch origin has never seen. Every other method below keeps
     * the best-effort discipline.
     */
    @Override
    public void createTask(TaskContext context, ObjectId lawCommit, BasePin pin, TaskState initialState) {
        delegate.createTask(context, lawCommit, pin, initialState);
        firstPush.deliver(context.taskId(), cloneDir, TaskIdSanitizer.branchName(context.taskId()));
    }

    @Override
    public void appendDecision(String taskId, Decision decision, TaskState resetState) {
        delegate.appendDecision(taskId, decision, resetState);
        pushFor(taskId, TaskLifecycleEvent.RESUMED);
    }

    @Override
    public void approveCheckpoint(String taskId, Position.AwaitingApproval gate, TaskState approved) {
        delegate.approveCheckpoint(taskId, gate, approved);
        pushFor(taskId, TaskLifecycleEvent.APPROVED);
    }

    @Override
    public void resumeFrom(String taskId, TaskState reset) {
        delegate.resumeFrom(taskId, reset);
        pushFor(taskId, TaskLifecycleEvent.RESUMED);
    }

    @Override
    public void recordOutcome(String taskId, TaskOutcome outcome, TrackerWrite trackerWrite) {
        delegate.recordOutcome(taskId, outcome, trackerWrite);
        pushFor(taskId, TaskOutcomeLifecycleEvent.of(outcome));
    }

    /**
     * Pushes after an event that landed or that the run already records, as the outcome record
     * pushed after its no-op: the tip may hold a commit an earlier push missed. A {@code StillAsked}
     * return asked nothing to land and pushes nothing; a refusal propagates and pushes nothing.
     */
    @Override
    public RunChange apply(String taskId, RunCommand command) {
        RunChange change = delegate.apply(taskId, command);
        if (!(change instanceof RunChange.StillAsked)) {
            pushFor(taskId, LifecycleWrite.eventOf(command));
        }
        return change;
    }

    private void pushFor(String taskId, TaskLifecycleEvent event) {
        push.pushAfter(taskId, event, cloneDir, TaskIdSanitizer.branchName(taskId));
    }
}
