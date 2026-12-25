package com.github.oinsio.gnomish.app.port;

import com.github.oinsio.gnomish.app.port.git.BasePin;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.gitobjects.ObjectId;

/**
 * The port through which the runner durably records a task's lifecycle — distinct from the
 * engine's round-scoped {@code AttemptPersistence} (design D1): it creates the task at start
 * ({@link #createTask}), and applies every later lifecycle event of the run through {@link
 * LifecycleEvents#apply}, the role this port extends. Where {@code AttemptPersistence} is driven by
 * the engine once per round, {@code TaskRepository} is driven by the runner once per lifecycle
 * event, and both seams are implemented by the same adapter over the same task branch (FR1, FR2).
 *
 * <p>No method takes a state the caller computed but {@link #createTask}, whose initial state no
 * earlier record holds: the task run decides inside the write what an event changes (design D17 of
 * model-task-run-aggregate). A run with no task branch implements {@link LifecycleEvents} alone
 * (D23), since the creation of a task takes a commit and a base pin it does not have.
 *
 * <p>Like {@code AttemptPersistence}, this is a strict port: an implementation
 * that cannot durably record a lifecycle event signals it by throwing rather
 * than by a return value, so the caller can treat a broken durability guarantee
 * as fatal instead of silently continuing on unrecorded state.
 *
 * <p>Implements FR1 of add-git-workflow; FR3 of harden-task-branch-contract.
 */
public interface TaskRepository extends LifecycleEvents {

    /**
     * Durably records the start of a new task: its {@link TaskContext} — identity,
     * title, body, and any decisions already known at start — together with the
     * commit the task originates from. Branch creation, worktree setup, and any
     * other origination machinery are adapter concerns (design D1, out of scope for
     * this port); this method only guarantees that the task's origin is durably
     * recorded so it can later be audited and used by resume/divergence checks
     * (FR7, D7).
     *
     * <p><b>The start point is a commit, never a name</b> (FR15, design D12 of
     * add-base-ref-resolution, revised 2026-09-10). The caller has already peeled its
     * law binding exactly once — {@code lawCommit} is that peel — so an implementer
     * resolves nothing: it verifies the object is a commit this repository holds and
     * starts the branch there. The parameter type is the enforcement. Passing a name
     * instead let git's bare-name lookup order (gitrevisions: {@code $GIT_DIR/<n>},
     * {@code refs/<n>}, {@code refs/tags/<n>}, {@code refs/heads/<n>}, {@code
     * refs/remotes/<n>}) answer with a stale local branch or a planted local tag,
     * while the law was read from the refreshed remote-tracking ref — law and branch
     * naming two different commits.
     *
     * <p>Implements FR1 of add-git-workflow.
     *
     * <p>The record includes the task's {@code initialState} (FR3, design D2 of
     * harden-task-branch-contract): the starting position the caller synthesized from
     * the frozen pipeline law, recorded in the <em>same</em> durable write as the
     * context. Without it, a run that dies before its first round completes leaves a
     * branch whose state is unreadable, and the resume that follows cannot tell an
     * unstarted task from a delivered one — the crash loop FR3 closes. Implementers
     * therefore SHALL NOT record the context alone and synthesize state later.
     *
     * @param context the new task's identity and description; never null
     * @param lawCommit the commit this task starts from — the peeled law commit, so the
     *     branch, the frozen law and the recorded {@code baseCommit} are one SHA by
     *     construction; never null
     * @param pin the durable base pin recorded beside the commit — the ref name, its
     *     namespace and the tier that produced it, so resume never re-resolves the base
     *     (FR7 of add-base-ref-resolution); {@link BasePin#UNPINNED} where no resolution
     *     named a ref; never null
     * @param initialState the task's starting state — positioned at the pipeline's
     *     first stage, no attempts burned, empty totals; never null
     */
    void createTask(TaskContext context, ObjectId lawCommit, BasePin pin, TaskState initialState);
}
