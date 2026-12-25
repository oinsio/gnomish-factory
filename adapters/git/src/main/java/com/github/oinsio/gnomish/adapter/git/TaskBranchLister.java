package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper;
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper;
import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException;
import com.github.oinsio.gnomish.app.port.git.TaskListRow;
import com.github.oinsio.gnomish.app.port.git.TaskListingFailedException;
import com.github.oinsio.gnomish.domain.branch.BranchShape;
import com.github.oinsio.gnomish.domain.engine.Position;
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.subprocess.Termination;
import com.github.oinsio.gnomish.untrustedtext.UntrustedParser;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Enumerates every {@code gnomish/*} branch already known to git — local {@code refs/heads/} and
 * remote-tracking {@code refs/remotes/origin/}, read-only, no fetch (FR13's list mode is an
 * overview of what the clone already has, unlike single-task lookup's narrow-fetch fallback) —
 * and reduces them to one {@link TaskListRow} per task, local tip preferred when a task has both.
 *
 * <p>Every branch yields exactly one row whatever its shape (FR16 of harden-task-branch-contract):
 * each ref is classified through {@link TipEnvelopeReader} first, and only a shape whose tip
 * carries readable envelopes is read for its stage, attempts and outcome. Delivered, bare,
 * pre-contract and quarantine branches render from their shape alone, so one unreadable branch
 * degrades to its own diagnostic row instead of failing the listing of the others (UX4).
 *
 * <p>The branch/ref name is never parsed for the taskId (design D16: sanitization is lossy) when the
 * tip can be read: each readable candidate's {@code task.json} is read via {@code git show
 * <ref>:.gnomish-task/task.json} to recover the authoritative taskId, the same idiom {@link
 * BranchStateReader} uses for a single task. A branch whose tip carries no {@code task.json} at all
 * has no other identifier to show, so its row falls back to the branch name — a display label for
 * a branch that is being reported as broken, never an identity claim. Deduplication keys on the
 * branch name throughout, so a task whose local tip is delivered and whose remote tip still carries
 * its files is one row, not two.
 *
 * <p>Per-branch degradation stops at the branch: the <em>enumeration</em> is not one. A ref
 * listing that did not run to its own exit, or that exited non-zero, established nothing about
 * which branches exist, so {@link #list} fails ({@link
 * com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException}, {@link
 * TaskListingFailedException}) rather than returning the empty listing that renders as a verified
 * "no tasks" (FR13 of harden-logging-observability). An enumeration that printed no branch is not yet
 * such a fact: git answers so, with exit 0, for a ref store that lost its list of tables, so it is
 * believed only when {@link RefLookup} confirms it (design D11 of fix-torn-pair-read).
 *
 * <p>Implements FR13 of add-git-workflow; FR16, FR2 of harden-task-branch-contract; FR13 of
 * harden-logging-observability; FR12, FR13 of fix-torn-pair-read.
 */
@UntrustedParser
public final class TaskBranchLister {

    private static final Logger log = LoggerFactory.getLogger(TaskBranchLister.class);

    private static final String LOCAL_PREFIX = TaskBranchRefs.HEAD_NAMESPACE;
    private static final String REMOTE_PREFIX = TaskBranchRefs.TRACKING_NAMESPACE;

    private final GitRunner runner;
    private final RefLookup refs;
    private final TipEnvelopeReader tipEnvelopeReader = new TipEnvelopeReader();

    public TaskBranchLister(GitRunner runner) {
        this.runner = runner;
        this.refs = new RefLookup(runner);
    }

    /**
     * Lists every distinct task with a {@code gnomish/*} branch in {@code cloneDir}, deduplicated
     * per branch name with the local tip preferred over a remote-tracking one.
     *
     * @param cloneDir the working directory of an existing git clone (the {@code --dir} target)
     * @return one row per task, in the order first encountered (local branches first); empty only
     *     when the enumeration ran and found no {@code gnomish/*} branch anywhere
     * @throws TaskListingFailedException if the ref enumeration exited non-zero
     * @throws BranchTipUnavailableException if the enumeration or the read of a branch was cut off
     *     before git exited, or if git printed no branch and the clone's ref store could not be read; a
     *     read git refused is that branch's {@link TaskListRow.Unread}
     */
    public List<TaskListRow> list(Path cloneDir) {
        Map<String, TaskListRow> byBranch = new LinkedHashMap<>();
        for (String ref : listRefs(cloneDir, LOCAL_PREFIX)) {
            byBranch.put(ref.substring(LOCAL_PREFIX.length()), readRow(cloneDir, ref, LOCAL_PREFIX));
        }
        for (String ref : listRefs(cloneDir, REMOTE_PREFIX)) {
            byBranch.computeIfAbsent(
                    ref.substring(REMOTE_PREFIX.length()), ignored -> readRow(cloneDir, ref, REMOTE_PREFIX));
        }
        // Git prints no ref at all from a store that it takes for an empty one. A listing that printed one
        // asks nothing more (design D11 of fix-torn-pair-read).
        if (byBranch.isEmpty()) {
            refs.requireNoneListed(cloneDir, LOCAL_PREFIX + "* and " + REMOTE_PREFIX + "*");
        }
        return List.copyOf(byBranch.values());
    }

    private List<String> listRefs(Path cloneDir, String prefix) {
        String pattern = prefix + "*";
        GitCommandResult result = runner.run(cloneDir, "for-each-ref", "--format=%(refname)", pattern);
        // An enumeration that never ran to its own exit established nothing about which branches
        // exist, so it must not answer with an empty listing — the same non-exit-is-not-a-fact
        // rule the tip reads apply ({@code GitShowTip}), one step earlier in the same pipeline.
        if (result.termination() != Termination.EXITED) {
            throw new BranchTipUnavailableException(
                    pattern, "for-each-ref", result.termination().name());
        }
        if (result.exitCode() != 0) {
            // An enumeration that git refused established nothing about which branches exist, so
            // the table it would feed is not an answer (FR13 of harden-logging-observability): the
            // command fails with the git evidence rather than printing "no tasks".
            // DEBUG, not WARN: the decision this failure forces is made one line down and reported
            //     to the operator as a command failure, so a second WARN would be one fault twice.
            // throwable-not-subject: git reported a status, not a thrown fault.
            log.debug(
                    "ref enumeration of {} exited {}: {}",
                    pattern,
                    result.exitCode(),
                    result.stderr().forLog());
            throw new TaskListingFailedException(pattern, result.exitCode(), result.stderr());
        }
        // @UntrustedParser warrant (design D11): every line kept is a ref name for-each-ref
        //     printed, held to the factory's own gnomish/ prefix below, and used only as a git
        //     revision argument — the rows a reader sees are rendered by the board renderer.
        return result.stdout()
                .forParsing()
                .lines()
                .filter(line -> !line.isBlank() && line.startsWith(prefix))
                .toList();
    }

    /**
     * Classifies one ref and reduces it to its row: content for a tip that carries readable
     * envelopes, the shape alone for every other branch (FR16), and git's refusal for a branch it
     * would not read (design D12 of fix-torn-pair-read). A read that was cut off before git exited
     * says nothing about this one branch, so it is thrown, as a cut-off enumeration is.
     */
    private TaskListRow readRow(Path cloneDir, String ref, String prefix) {
        String branchName = ref.substring(prefix.length());
        try {
            return classifiedRow(cloneDir, ref, branchName);
        } catch (BranchTipUnavailableException refusal) {
            if (refusal.cutOff().isPresent()) {
                throw refusal;
            }
            // DEBUG, not WARN: the row, or the caller that throws the refusal, reports it.
            log.debug("branch {} is listed as unread: git refused the read of its pair", branchName, refusal);
            return new TaskListRow.Unread(branchName, refusal);
        }
    }

    private TaskListRow classifiedRow(Path cloneDir, String ref, String branchName) {
        // The branch name's core string is the register's task part (design D13 of
        // tighten-spec-contract): it only selects the register, never the identity shown.
        BranchTipSource source = RefTipSource.at(runner, cloneDir, branchName, ref);
        return switch (tipEnvelopeReader.read(source)) {
            case TipEnvelopeRead.NoState(BranchShape shape) -> new TaskListRow.Read(branchName, null, 0, null, shape);
            case TipEnvelopeRead.Loaded(BranchShape shape, UntrustedText taskJson, UntrustedText stateJson) ->
                contentRow(shape, taskJson, stateJson);
        };
    }

    private static TaskListRow contentRow(BranchShape shape, UntrustedText taskJson, UntrustedText stateJson) {
        var taskContent = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(taskJson));
        TaskState state = StateJsonMapper.fromDto(StateJsonMapper.readDto(stateJson));
        return new TaskListRow.Read(
                taskContent.context().taskId(),
                stageName(state),
                state.attemptsUsed(),
                outcomeLabel(taskContent.outcome()),
                shape);
    }

    private static @Nullable String stageName(TaskState state) {
        return switch (state.position()) {
            case Position.AtStage atStage -> atStage.name();
            // FR1 of make-checkpoint-gate-durable: a task held at a gate lists under the stage that passed.
            case Position.AwaitingApproval gate -> gate.stage();
            case Position.PipelineEnd ignored -> null;
        };
    }

    private static @Nullable String outcomeLabel(@Nullable RecordedOutcome outcome) {
        return switch (outcome) {
            case null -> null;
            case RecordedOutcome.Completed ignored -> "completed";
            case RecordedOutcome.Paused ignored -> "paused";
            case RecordedOutcome.Escalated ignored -> "escalated";
            case RecordedOutcome.Aborted ignored -> "aborted";
        };
    }
}
