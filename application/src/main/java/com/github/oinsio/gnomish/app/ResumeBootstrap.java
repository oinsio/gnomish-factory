package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.git.BasePin;
import com.github.oinsio.gnomish.app.port.git.LocalTaskBranch;
import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import java.nio.file.Path;
import org.jspecify.annotations.Nullable;

/**
 * The handoff bundle {@link GitResumeRunner#bootstrap} produces once a resumed task's branch is
 * located, its worktree materialized, and its {@code task.json} loaded and version-gated (FR8,
 * design D9, task 4.6): everything the outcome-driven continuation (task 4.7) needs to switch on
 * {@code outcome} without re-deriving any of it.
 *
 * <p>{@code outcome} is kept at the DTO level ({@link RecordedOutcome}, not the domain {@code
 * TaskOutcome}) for the same reason {@code TaskRecord} does — {@code task.json} alone lacks
 * {@code state.json}'s {@code finalState} needed to rebuild a full domain {@code TaskOutcome};
 * task 4.7 is expected to join this with a freshly-read {@code state.json} the way {@code
 * GitTaskRepository} does internally.
 *
 * <p>Implements FR8 of add-git-workflow.
 *
 * <p>Kept in sync with {@link ContainerResumeBootstrap}: both carry {@code baseCommit} and {@code
 * pin} with identical semantics for the resume law rebind, since neither field is part of the
 * shared {@link ResumedBranch} contract.
 *
 * @param taskId the tracker's original (un-sanitized) taskId, as supplied to {@code --resume}
 * @param context the resumed task's identity, description and decisions, read from {@code
 *     task.json}
 * @param outcome the task's recorded outcome at the DTO level, or {@code null} if the last visit
 *     ended without recording one (process death, FR8's "outcome null" case)
 * @param lastEscalation the last escalation report, or {@code null} if the task was never
 *     escalated
 * @param worktreePath the materialized worktree's absolute path; ready to use as-is
 * @param branch the task's local branch as the adoption owner answered it (design D10 of
 *     fix-terminal-receipt-convergence); its short name is {@link #branchName()}
 * @param baseCommit the commit the task branch was created from, as recorded in {@code task.json}
 *     — the resume law rebind's fallback pinned-ref-name input, used only when {@code baseRef} is
 *     {@code null} (a legacy branch, FR7 of add-base-ref-resolution)
 * @param trackerWritePending {@code true} when the branch's recorded terminal park still has an
 *     unconfirmed tracker write — the durable "tracker-write pending" marker reconcile-on-resume
 *     reads to distinguish an orphaned park (deferred park, zero engine rounds) from a settled one
 *     (normal resume); FR10, D10 of add-claim-heartbeat
 * @param pin the branch's durable base pin, or {@link BasePin#UNPINNED} for a legacy {@code
 *     baseCommit}-only document (FR7 of add-base-ref-resolution). The resume law rebind reads its
 *     ref name and its kind — the namespace to fetch (D7, revised 2026-09-10) — and never its rule:
 *     resume re-resolves a ref, it does not re-derive the audit-trail rule
 */
public record ResumeBootstrap(
        String taskId,
        TaskContext context,
        @Nullable RecordedOutcome outcome,
        @Nullable EscalationReport lastEscalation,
        Path worktreePath,
        LocalTaskBranch branch,
        String baseCommit,
        boolean trackerWritePending,
        BasePin pin)
        implements ResumedBranch {}
