package com.github.oinsio.gnomish.adapter.git;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.github.oinsio.gnomish.adapter.git.state.EgressCursorDto;
import com.github.oinsio.gnomish.adapter.git.state.StateJsonDto;
import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper;
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonDto;
import com.github.oinsio.gnomish.adapter.git.state.TaskStateJson;
import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException;
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent;
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource;
import com.github.oinsio.gnomish.domain.branch.EnvelopePaths;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.gitobjects.CommitIdentity;
import com.github.oinsio.gnomish.gitobjects.CommitMetadata;
import com.github.oinsio.gnomish.gitobjects.GitObjects;
import com.github.oinsio.gnomish.gitobjects.GitObjectsInterruptedException;
import com.github.oinsio.gnomish.gitobjects.ObjectId;
import com.github.oinsio.gnomish.gitobjects.StaleTipException;
import com.github.oinsio.gnomish.gitobjects.TreeEdit;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The bare-object commit-building plumbing behind {@link GitObjectsTaskRepository} (design D19):
 * reading the current {@code task.json} at the registered commit, serializing an updated one into a tree
 * edit, and building the lifecycle commit with git's atomic compare-and-swap. {@link
 * GitObjectsTaskRepository} decides which transition to record and hands the commit-building to
 * this class, so the repository above holds no path spelling and no commit metadata of its own.
 *
 * <p>Crash consistency: one transition is one commit, so the compare-and-swap inside {@link #build}
 * is its only durable step. A kill before it leaves the tip unchanged, and the next pickup reads
 * the previous envelope pair and re-drives the transition: recovery is a plain roll-forward.
 *
 * <p>Every message it builds goes out through {@link #metadata(String, String)}, which stamps the
 * tenure's claim epoch as a trailer (FR13 of harden-task-branch-contract) — the container-mode twin
 * of what {@link GitTaskRepository} does on the host for the commits it writes in its worktree, and
 * the reason there is one message-building method here rather than a stamp at each call site. The
 * host's cleanup commit is not one of those: {@link GitTaskRepository#finishCleanup} builds it
 * through this writer too (design D8 of fix-terminal-receipt-convergence).
 */
record TaskLifecycleCommitWriter(GitObjects gitObjects, CommitIdentity identity, Instant now, ClaimEpochSource epochs) {

    private static final Logger log = LoggerFactory.getLogger(TaskLifecycleCommitWriter.class);

    /**
     * The factory's own identity, the author and committer of every lifecycle commit written over
     * bare objects when none is supplied (design D19) — the container's, and the host's cleanup
     * commit since it moved onto this writer (design D8 of fix-terminal-receipt-convergence).
     */
    static final CommitIdentity FACTORY_IDENTITY = new CommitIdentity("gnomish-factory", "gnomish-factory@localhost");

    /** {@code task.json} is a small factory-authored document; a 1&nbsp;MiB read cap is generous. */
    private static final long TASK_JSON_SIZE_CAP = 1L << 20;

    /**
     * The {@code task.json} at {@code at} — the registered commit the write stands over ({@link
     * LifecycleRange.Closing#registered}; design D26 of harden-verification-integrity), never the tip,
     * so what the write rewrites is the register's envelope whatever stands above it: the committed
     * text and its raw wire DTO. The rewrites read it
     * this way rather than through the domain record: the recorded outcome, decisions, and
     * escalation are preserved verbatim, which rebuilding from a domain outcome could not do (the
     * host twin, {@link RequiredTaskJson}, reads it the same way and for the same reason), and the
     * outcome rewrite asks the committed text whether its document is already there ({@link
     * CommittedTaskJson#carries}).
     */
    CommittedTaskJson readCommitted(String taskId, ObjectId at, TaskLifecycleEvent event) {
        byte[] bytes;
        try {
            bytes = gitObjects.readBlob(at, EnvelopePaths.TASK_JSON_PATH, TASK_JSON_SIZE_CAP);
        } catch (RuntimeException e) {
            throw new GitTaskRepositoryException(taskId, event, "reading task.json", e);
        }
        return CommittedTaskJson.parse(UntrustedText.branchDocument(new String(bytes, StandardCharsets.UTF_8)));
    }

    /**
     * The {@code state.json} at {@code at} — the registered commit, as {@link #readCommitted} — as its raw wire DTO, for a write whose refusal rule rests on the
     * recorded position (the approval, FR3 of make-checkpoint-gate-durable). Required, as {@link
     * #readCommitted} is: a failed read refuses the write instead of deciding on nothing — unlike
     * {@link #tipStateCursor}, whose degraded answer only costs a re-read.
     */
    StateJsonDto readCommittedState(String taskId, ObjectId at, TaskLifecycleEvent event) {
        byte[] bytes;
        try {
            bytes = gitObjects.readBlob(at, EnvelopePaths.STATE_JSON_PATH, TASK_JSON_SIZE_CAP);
        } catch (RuntimeException e) {
            throw new GitTaskRepositoryException(taskId, event, "reading state.json", e);
        }
        return StateJsonMapper.readDto(UntrustedText.branchDocument(new String(bytes, StandardCharsets.UTF_8)));
    }

    /**
     * The registered commit's {@code state.json}, carried unchanged into an {@code Aborted} outcome
     * commit, so its envelope is the registered one whatever a refused range above it changed (design
     * D26 of harden-verification-integrity); none when the registered commit carries none.
     */
    List<TreeEdit> registeredState(String taskId, ObjectId registered, TaskLifecycleEvent event) {
        if (!gitObjects.exists(registered, EnvelopePaths.STATE_JSON_PATH)) {
            return List.of();
        }
        try {
            return List.of(new TreeEdit.PutFile(
                    EnvelopePaths.STATE_JSON_PATH,
                    gitObjects.readBlob(registered, EnvelopePaths.STATE_JSON_PATH, TASK_JSON_SIZE_CAP)));
        } catch (RuntimeException e) {
            throw new GitTaskRepositoryException(taskId, event, "reading state.json", e);
        }
    }

    String serializeTaskJson(String taskId, TaskJsonDto dto, TaskLifecycleEvent event) {
        try {
            return TaskStateJson.mapper().writeValueAsString(dto);
        } catch (JsonProcessingException e) {
            throw new GitTaskRepositoryException(taskId, event, "serializing task.json", e);
        }
    }

    List<TreeEdit> putTaskJson(String taskId, TaskJsonDto dto, TaskLifecycleEvent event) {
        return putTaskJson(serializeTaskJson(taskId, dto, event));
    }

    List<TreeEdit> putTaskJson(String json) {
        return List.of(new TreeEdit.PutFile(EnvelopePaths.TASK_JSON_PATH, json.getBytes(StandardCharsets.UTF_8)));
    }

    /**
     * The two tree edits of a lifecycle commit that carries both envelopes: {@code task.json} and
     * the {@code state.json} beside it (FR3, FR4 of harden-task-branch-contract) — the synthesized
     * initial state at STARTED, the attempt-counter reset at RESUMED. Mutually-implied fields land
     * in one commit, so no kill window freezes a branch carrying one without the other.
     *
     * <p>{@code egressCursor} is the position the tip already carries, handed back in (FR5 of
     * fix-denial-attribution-durability). A lifecycle rewrite performs no denial read, so it has no
     * position of its own — and regenerating {@code state.json} without one erases what the last
     * attempt committed, sending the resumed run back to a full log re-read on a branch that knew
     * exactly where it stopped. The caller reads it from the tip through {@link #tipStateCursor};
     * a branch being created has none and passes {@code null}.
     */
    List<TreeEdit> putTaskAndState(
            String taskId,
            TaskJsonDto dto,
            TaskState state,
            @Nullable EgressCursorDto egressCursor,
            TaskLifecycleEvent event) {
        try {
            byte[] stateJson = TaskStateJson.mapper()
                    .writeValueAsString(StateJsonMapper.toDto(state, egressCursor))
                    .getBytes(StandardCharsets.UTF_8);
            List<TreeEdit> edits = new ArrayList<>(putTaskJson(taskId, dto, event));
            edits.add(new TreeEdit.PutFile(EnvelopePaths.STATE_JSON_PATH, stateJson));
            return List.copyOf(edits);
        } catch (JsonProcessingException e) {
            throw new GitTaskRepositoryException(taskId, event, "serializing state.json", e);
        }
    }

    /**
     * The denial cursor the tip's {@code state.json} carries, for a lifecycle rewrite to carry
     * forward (FR5 of fix-denial-attribution-durability).
     *
     * <p>Best-effort for the answers a finished read can give: a tip with no state file, no cursor
     * in it, or a state file this factory cannot parse yields none, and the rewrite proceeds
     * cursorless — losing the position costs the next run a full re-read of the guard's log tail,
     * never a denial, so it must not fail a transition that is otherwise sound.
     *
     * <p>An interrupted read gives no answer at all, so {@link GitObjectsInterruptedException}
     * passes through instead (NFR-R2 of fix-envelope-medium): degrading there would rewrite the
     * file without the position the last attempt committed, and the lifecycle commit that follows
     * would make that erasure durable — while the refusal aborts a transition that is restartable,
     * since no commit has been built.
     *
     * <p>Kept in sync with {@link StateFileWrite} (its {@code currentCursor}): both read the
     * cursor from the tip's {@code state.json} and carry it into the regenerated file, and both
     * degrade to no cursor — never to a failure — when the committed document answers that there
     * is none to carry, and both refuse — never degrade — when the read never ran to its own exit.
     * The two name that outcome by different types, because the media classify it at different
     * seams: a {@link GitObjectsInterruptedException} from the bare-object reader here, a {@code
     * BranchTipUnavailableException} from the subprocess gate there. This medium has no deadline,
     * so an interrupt is the only way it arises. The two reach the same commit by different
     * mechanisms (this one a blob through the bare-object reader, that one a {@code git show}
     * subprocess), so no shared implementation is available to enforce it.
     *
     * @param taskId the task being rewritten; for the trace of a degraded read
     * @param tip the commit the rewrite builds on
     * @return the tip's committed cursor, or {@code null} when there is none to carry
     */
    @Nullable
    EgressCursorDto tipStateCursor(String taskId, ObjectId tip) {
        try {
            byte[] bytes = gitObjects.readBlob(tip, EnvelopePaths.STATE_JSON_PATH, TASK_JSON_SIZE_CAP);
            return StateJsonMapper.readDto(UntrustedText.branchDocument(new String(bytes, StandardCharsets.UTF_8)))
                    .egressCursor();
        } catch (GitObjectsInterruptedException e) {
            throw e;
        } catch (RuntimeException e) {
            log.debug(
                    "no committed denial cursor to carry forward for task {}: the tip's state.json is absent or"
                            + " unreadable; the next run reads its denial source from the start",
                    taskId,
                    e);
            return null;
        }
    }

    // Void, not the ObjectId git hands back: no caller has ever used the new commit id — the ref
    // is already advanced by the compare-and-swap inside, so "which commit" is a question every
    // reader answers by resolving the ref. A returned id nobody reads is a value no test can
    // assert, which is exactly the shape that leaves an unkillable mutant behind.
    //
    // The operator's admission (design D27 of harden-verification-integrity) passes no edit, and its
    // message carries the range it closes as a trailer ({@link AdmissionTrailer}).
    void commit(String taskId, List<TreeEdit> edits, TaskLifecycleEvent event, LifecycleRange.Closing closing) {
        CommitMetadata metadata = metadata(taskId, event);
        if (event == TaskLifecycleEvent.ADMITTED) {
            metadata = stamped(AdmissionTrailer.append(metadata.message(), closing.reading()));
        }
        build(taskId, PairCommitWrite.Draft.of(edits, metadata), event, closing);
    }

    /**
     * The branch's first closing commit, on {@code base}: the branch and its register are created
     * together and must not exist yet (design D23 of harden-verification-integrity).
     */
    void create(String taskId, ObjectId base, List<TreeEdit> edits, TaskLifecycleEvent event) {
        write(
                taskId,
                event,
                () -> new PairCommitWrite(gitObjects)
                        .createFirst(taskId, base, PairCommitWrite.Draft.of(edits, metadata(taskId, event))));
    }

    /**
     * The bare-objects medium's task-lifecycle commit choke point — every lifecycle transition
     * recorded without a worktree passes through here, so the FR2 anchor of
     * harden-logging-observability sits here rather than at each caller. A lifecycle commit is a
     * closing commit on the tip (design D22 of harden-verification-integrity): it lands through the
     * pair's owner ({@link PairCommitWrite}) with the reading and the judgement of {@code closing};
     * a refused range only for the {@code Aborted} outcome (D26).
     *
     * <p>Kept in sync with {@link GitTaskRepository}: both media log one INFO line per lifecycle
     * transition, after the commit succeeds, naming the task and the event — an anchor states that
     * the transition is on the branch, and a failed commit has not put it there.
     */
    void build(String taskId, PairCommitWrite.Draft draft, TaskLifecycleEvent event, LifecycleRange.Closing closing) {
        var pair = new PairCommitWrite(gitObjects);
        write(taskId, event, () -> {
            if (event == TaskLifecycleEvent.ABORTED) {
                pair.landAbort(taskId, draft, closing.reading(), closing.judged());
            } else {
                var _ = pair.land(taskId, draft, closing.reading(), closing.judged());
            }
        });
    }

    private static void write(String taskId, TaskLifecycleEvent event, Runnable landing) {
        try {
            landing.run();
        } catch (StaleTipException e) {
            throw new GitTaskRepositoryException(taskId, event, "advancing task branch (tip moved concurrently)", e);
        } catch (RuntimeException e) {
            throw new GitTaskRepositoryException(taskId, event, "building lifecycle commit", e);
        }
        log.info("task lifecycle commit written for task {}: event={}", taskId, event);
    }

    CommitMetadata metadata(String taskId, TaskLifecycleEvent event) {
        return metadata(taskId, ServiceCommitMessages.taskEvent(event));
    }

    CommitMetadata metadata(String taskId, String message) {
        return stamped(ClaimEpochTrailer.stamp(message, epochs.epochFor(taskId).orElse(null)));
    }

    /** The metadata of a message already carrying its trailers. */
    private CommitMetadata stamped(String message) {
        return new CommitMetadata(identity, now, identity, now, message);
    }
}
