package com.github.oinsio.gnomish.adapter.git;

import com.fasterxml.jackson.core.JsonProcessingException;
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
import com.github.oinsio.gnomish.gitobjects.ObjectId;
import com.github.oinsio.gnomish.gitobjects.StaleTipException;
import com.github.oinsio.gnomish.gitobjects.TreeEdit;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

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
 * <p>Every message it builds is the subject of the write's {@link TaskLifecycleEvent} ({@link
 * ServiceCommitMessages#subject}; design D6 of fix-untruthful-operator-reports): a caller names the
 * event and never passes a message. It goes out through one private method, which stamps the
 * tenure's claim epoch as a trailer (FR13 of harden-task-branch-contract) — the container-mode twin
 * of what {@link GitTaskRepository} does on the host for the commits it writes in its worktree, and
 * the reason there is one message-building method here rather than a stamp at each call site. The
 * host's cleanup commit is not one of those: {@link GitTaskRepository#finishCleanup} builds it
 * through this writer too (design D8 of fix-terminal-receipt-convergence).
 */
record TaskLifecycleCommitWriter(GitObjects gitObjects, CommitIdentity identity, Instant now, ClaimEpochSource epochs) {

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
     * #readCommitted} is: a failed read refuses the write instead of deciding on nothing.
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
     * <p>{@code state.json} is rendered from {@code state} alone: nothing is carried from the
     * tip's document, so a read position an earlier contract wrote there disappears at this
     * rewrite (FR10 of fix-egress-denial-channel, design D10).
     */
    List<TreeEdit> putTaskAndState(String taskId, TaskJsonDto dto, TaskState state, TaskLifecycleEvent event) {
        return putTaskAndState(taskId, serializeTaskJson(taskId, dto, event), state, event);
    }

    /** As {@link #putTaskAndState(String, TaskJsonDto, TaskState, TaskLifecycleEvent)}, the task file already serialized. */
    List<TreeEdit> putTaskAndState(String taskId, String taskJson, TaskState state, TaskLifecycleEvent event) {
        try {
            byte[] stateJson = TaskStateJson.mapper()
                    .writeValueAsString(StateJsonMapper.toDto(state))
                    .getBytes(StandardCharsets.UTF_8);
            List<TreeEdit> edits = new ArrayList<>(putTaskJson(taskJson));
            edits.add(new TreeEdit.PutFile(EnvelopePaths.STATE_JSON_PATH, stateJson));
            return List.copyOf(edits);
        } catch (JsonProcessingException e) {
            throw new GitTaskRepositoryException(taskId, event, "serializing state.json", e);
        }
    }

    /**
     * Lands the lifecycle commit of {@code event} with {@code edits}. The operator's admission
     * (design D27 of harden-verification-integrity) passes no edit, and its message carries the range
     * it closes as a trailer ({@link AdmissionTrailer}).
     *
     * <p>A caller that reports the commit takes the returned id. It does not resolve the branch
     * again, because another writer may have moved the branch since (FR6 of fix-torn-pair-read,
     * design D5).
     *
     * @return the commit this write created, for every event, the abort included
     * @throws GitTaskRepositoryException if the commit did not land; nothing moved then
     */
    ObjectId commit(String taskId, List<TreeEdit> edits, TaskLifecycleEvent event, LifecycleRange.Closing closing) {
        CommitMetadata metadata = metadata(taskId, event);
        if (event == TaskLifecycleEvent.ADMITTED) {
            metadata = stamped(AdmissionTrailer.append(metadata.message(), closing.reading()));
        }
        return build(taskId, PairCommitWrite.Draft.of(edits, metadata), event, closing);
    }

    /**
     * The branch's first closing commit, on {@code base}: the branch and its register are created
     * together and must not exist yet (design D23 of harden-verification-integrity).
     *
     * @return the commit this write created, as {@link #commit} returns it
     */
    ObjectId create(String taskId, ObjectId base, List<TreeEdit> edits, TaskLifecycleEvent event) {
        return write(
                taskId,
                event,
                () -> new PairCommitWrite(gitObjects)
                        .createFirst(taskId, base, PairCommitWrite.Draft.of(edits, metadata(taskId, event))));
    }

    /**
     * The bare-objects medium's task-lifecycle commit choke point — every lifecycle transition
     * recorded without a worktree passes through here, so the FR2 anchor of
     * harden-logging-observability ({@link LifecycleAnchor}, its one emitter, called once the commit
     * has landed) is called here rather than at each caller. A lifecycle commit is a
     * closing commit on the tip (design D22 of harden-verification-integrity): it lands through the
     * pair's owner ({@link PairCommitWrite}) with the reading and the judgement of {@code closing};
     * a refused range only for the {@code Aborted} outcome (D26).
     *
     * @return the commit this write created
     */
    ObjectId build(
            String taskId, PairCommitWrite.Draft draft, TaskLifecycleEvent event, LifecycleRange.Closing closing) {
        var pair = new PairCommitWrite(gitObjects);
        return write(
                taskId,
                event,
                () -> event == TaskLifecycleEvent.ABORTED
                        ? pair.landAbort(taskId, draft, closing.reading(), closing.judged())
                        : pair.land(taskId, draft, closing.reading(), closing.judged()));
    }

    private static ObjectId write(String taskId, TaskLifecycleEvent event, Supplier<ObjectId> landing) {
        ObjectId landed;
        try {
            landed = landing.get();
        } catch (StaleTipException e) {
            throw new GitTaskRepositoryException(taskId, event, "advancing task branch (tip moved concurrently)", e);
        } catch (RuntimeException e) {
            throw new GitTaskRepositoryException(taskId, event, "building lifecycle commit", e);
        }
        LifecycleAnchor.written(taskId, event);
        return landed;
    }

    private CommitMetadata metadata(String taskId, TaskLifecycleEvent event) {
        return stamped(ClaimEpochTrailer.stamp(
                ServiceCommitMessages.subject(event), epochs.epochFor(taskId).orElse(null)));
    }

    /** The metadata of a message already carrying its trailers. */
    private CommitMetadata stamped(String message) {
        return new CommitMetadata(identity, now, identity, now, message);
    }
}
