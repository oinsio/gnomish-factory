package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.git.TaskStoreGit;
import com.github.oinsio.gnomish.app.take.DecisionAck;
import com.github.oinsio.gnomish.app.take.TrackerAdvisoryNote;
import com.github.oinsio.gnomish.domain.engine.TaskState;

/**
 * What a picked-up branch still owes the tracker for a decision already durable on it, settled before
 * the engine runs a round — the two external effects whose intent is a decision commit, each with its
 * own receipt rule:
 *
 * <ul>
 *   <li>a human decision's acknowledge, when the tracker still reports the reply as pending — the
 *       kill window between the decision commit and its acknowledge (FR12 of
 *       harden-task-branch-contract), re-driven as an upsert, so no duplicate;
 *   <li>an arbiter decision's advisory note, when the tip is {@code Answered} and its last decision
 *       an arbiter wrote — the kill window between the decision commit and the note (D12 step 5 of
 *       add-decision-arbiter), re-driven at least once by {@link TrackerAdvisoryNote#repostIfOwed}.
 * </ul>
 *
 * <p>Both media reach it through the one loaded-branch routing table ({@link TakeLoadedBranchRoutes}),
 * on the route that continues a tip with no recorded outcome, so host and container pickups owe and
 * settle the same effects.
 *
 * <p>Implements FR12 of harden-task-branch-contract; FR8, NFR-R1 of add-decision-arbiter.
 */
final class AnsweredTipRedrive {

    private AnsweredTipRedrive() {}

    /**
     * Settles what {@code branch} owes the tracker of {@code order} before its continuation runs.
     *
     * @param order the take order of the claimed task: its tracker, its identity and its clone;
     *     never null
     * @param store the task store the arbiter's last decision is read through; never null
     * @param branch the loaded branch; never null
     * @param finalState the state the tip records; never null
     */
    static void settle(TakeOrder order, TaskStoreGit store, ResumedBranch branch, TaskState finalState) {
        if (branch.outcome() != null || branch.context().decisions().isEmpty()) {
            return;
        }
        String owed = DecisionAck.unacknowledged(order.tracker().collectDecisions(order.ref()), branch.context());
        if (owed != null) {
            DecisionAck.redriveAcknowledge(order.tracker(), order.ref(), branch.context(), owed);
        }
        new TrackerAdvisoryNote(order.tracker(), order.ref(), store, order.run().cloneDir())
                .repostIfOwed(branch.taskId(), branch.context(), finalState, branch.outcome());
    }
}
