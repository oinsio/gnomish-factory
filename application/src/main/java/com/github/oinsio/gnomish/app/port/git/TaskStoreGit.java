package com.github.oinsio.gnomish.app.port.git;

import com.github.oinsio.gnomish.app.port.TaskRepository;
import com.github.oinsio.gnomish.app.project.RegisteredClone;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.domain.engine.port.AttemptPersistence;
import java.nio.file.Path;
import java.util.Optional;

/**
 * The task-store capabilities a use case needs: the lifecycle {@link TaskRepository} for a clone,
 * the round-by-round {@link AttemptPersistence} for a task's worktree, and the reconstructed usage
 * history of a task.
 *
 * <p>The first two are factory methods rather than plain calls because both existing ports carry
 * per-run identity — a repository is rooted at one registered clone, a persistence at one
 * worktree and taskId. Binding that identity here is what lets a use case ask for the port it needs
 * without naming the backend that implements it (FR12b, design D12 of split-into-modules); it is
 * also what keeps a run's collaborators coherent, since one bound instance hands out collaborators
 * that all share the same underlying backend.
 *
 * <p>Implements FR1, FR14, NFR-C1 of add-git-workflow; FR12b of split-into-modules; FR3, FR9 of
 * add-project-registry.
 */
public interface TaskStoreGit {

    /**
     * The lifecycle repository rooted at {@code clone}.
     *
     * @param clone the registered clone that holds the task branches; its worktree folder is where
     *     task worktrees are materialized (FR9, NFR-R2 of add-project-registry); never null
     * @return the repository; never null
     */
    TaskLifecycleStore taskRepository(RegisteredClone clone);

    /**
     * The round persistence for the task executing in {@code worktree}, over the run's round cell:
     * the base of each round's boundary is the round's registered snapshot, or the tip the round
     * opened on (design D22 of migrate-verify-to-executor-contract).
     *
     * @param worktree the task's worktree; never null
     * @param taskId the tracker's original taskId; never null
     * @param rounds the run's round cell, the one its round source opens rounds in; never null
     * @return the persistence; never null
     */
    AttemptPersistence attemptPersistence(Path worktree, String taskId, CurrentRound rounds);

    /**
     * Reads back the last durably recorded task state at {@code taskId}'s registered commit — the
     * commit its factory register names (design D13 of tighten-spec-contract), never the tip of
     * {@code worktree}'s branch, where the gnome commits; after a completed run, the last state the
     * round persistence committed.
     *
     * <p>Absence is a value, not a fault (design D1, D2 of fix-envelope-medium): an empty result
     * means the registered commit carries no state envelope — a pre-contract commit, or the
     * cleanup commit that removed the state directory — or that the task has no register at all.
     * A read that never ran to its own exit is the one failure that escapes, as {@link
     * BranchTipUnavailableException}: it established nothing, so it must not be read as absence
     * (NFR-R2).
     *
     * <p>Implements FR1, NFR-R2 of fix-envelope-medium; FR13, NFR-S2 of tighten-spec-contract.
     *
     * @param worktree the task's worktree, the repository the read runs in; never null
     * @param taskId the tracker's original taskId, naming the register; never null
     * @return the recorded state, or empty when the registered commit carries no state envelope;
     *     never null
     * @throws BranchTipUnavailableException if the read did not run to its own exit, or the
     *     registered commit carries a state envelope that git could not read
     */
    Optional<TaskState> readRecordedState(Path worktree, String taskId);

    /**
     * Reads both documents of the task at one registered commit, with the same absence and
     * unavailability contract as {@link #readRecordedState}. The register is read once: a closing
     * commit that lands meanwhile changes neither document (design D7 of fix-torn-pair-read). The
     * outcome, the decisions, the base pin a resume binds its law from and the position it continues
     * at all come from that one commit.
     *
     * <p>Implements FR1, NFR-R2 of fix-envelope-medium; FR13, NFR-S2 of tighten-spec-contract; FR8
     * of fix-torn-pair-read.
     *
     * @param worktree the task's worktree, the repository the read runs in; never null
     * @param taskId the tracker's original taskId, naming the register; never null
     * @return the two documents, or empty when the registered commit carries no task envelope;
     *     never null
     * @throws BranchTipUnavailableException if the read did not run to its own exit, or the
     *     registered commit carries a state envelope that git could not read
     */
    Optional<RecordedTask> readRecordedTask(Path worktree, String taskId);

    /**
     * Reconstructs {@code taskId}'s per-round usage history.
     *
     * @param cloneDir the clone to walk; never null
     * @param taskId the tracker's original taskId; never null
     * @return the reconstructed history, or a not-found result; never null
     */
    UsageHistoryResult usageHistory(Path cloneDir, String taskId);

    /**
     * Reads the last decision {@code taskId}'s registered commit records, with its number and the
     * commit of the task's own first-parent history that appended it (design D9, D12 step 5 of
     * add-decision-arbiter): the one read the advisory note of an arbiter's decision is built from, on
     * the live path right after the decision commit and on the pickup of an {@code Answered} tip.
     *
     * <p>Implements FR8, NFR-R1 of add-decision-arbiter.
     *
     * @param cloneDir the factory clone the task branch and its register live in; never null
     * @param taskId the tracker's original taskId, naming the register; never null
     * @return the last recorded decision, or empty when the task has no register or records no
     *     decision; never null
     * @throws BranchTipUnavailableException if a read did not run to its own exit
     */
    Optional<RecordedDecision> lastDecision(Path cloneDir, String taskId);
}
