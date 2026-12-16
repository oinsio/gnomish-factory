package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The one emitter of the task-lifecycle anchor line (FR2 of harden-logging-observability): one INFO
 * line per lifecycle commit, naming the task and the event by its word ({@link
 * TaskLifecycleEvent#word}), the word the commit's subject carries, so the log and {@code git log}
 * name one commit alike (FR1, FR2 of fix-untruthful-operator-reports, design D6).
 *
 * <p>Both media call it at their commit choke points — {@link GitTaskRepository} for the commits it
 * writes in its worktree, {@link TaskLifecycleCommitWriter} for those written over bare objects —
 * and only after the commit succeeds: an anchor states that the transition is on the branch, and a
 * failed commit has not put it there (its failure travels as the thrown {@code
 * GitTaskRepositoryException}). Once a declared pair of two log statements, the line has this one
 * owner (design D10 of fix-untruthful-operator-reports, preference 1).
 */
final class LifecycleAnchor {

    private static final Logger log = LoggerFactory.getLogger(LifecycleAnchor.class);

    private LifecycleAnchor() {}

    /**
     * Logs that the lifecycle commit of {@code event} is on {@code taskId}'s branch.
     *
     * @param taskId the task whose branch carries the commit
     * @param event the lifecycle write the commit records
     */
    static void written(String taskId, TaskLifecycleEvent event) {
        log.info("task lifecycle commit written for task {}: event={}", taskId, event.word());
    }
}
