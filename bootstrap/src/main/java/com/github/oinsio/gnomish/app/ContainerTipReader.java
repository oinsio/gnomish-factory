package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.adapter.git.FactoryRegisterRead;
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner;
import com.github.oinsio.gnomish.adapter.git.RefTipSource;
import com.github.oinsio.gnomish.adapter.git.SnapshotTipCheck;
import com.github.oinsio.gnomish.adapter.git.TaskBranchRefs;
import com.github.oinsio.gnomish.adapter.git.TaskStateHistory;
import com.github.oinsio.gnomish.adapter.git.TipRecordedDenials;
import com.github.oinsio.gnomish.adapter.git.state.StateJsonDto;
import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper;
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper;
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer;
import com.github.oinsio.gnomish.app.port.git.PendingVerification;
import com.github.oinsio.gnomish.app.port.git.TaskRecord;
import com.github.oinsio.gnomish.domain.branch.EnvelopePaths;
import com.github.oinsio.gnomish.domain.engine.DenialIdentity;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.gitobjects.GitObjects;
import com.github.oinsio.gnomish.gitobjects.MissingObjectException;
import com.github.oinsio.gnomish.gitobjects.ObjectId;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Everything a container run reads back from its task branch as bare git objects, with no working
 * copy and no live box (FR6, FR17 of add-sandbox-core): the registered commit's {@code state.json}
 * and {@code task.json}, the interrupted verification it may name, the local tip a terminal
 * boundary reconciles, and the denial identities the tip records. Every read of a file is at the
 * task's registered commit, never at the branch tip (design D13 of tighten-spec-contract): the
 * mid-round harvest moves the branch alone, so the tip may carry what the gnome wrote.
 *
 * <p>An instance per run, built by {@link ContainerRunSupport} over the run's clone and its
 * bare-object facade; the two static reads of the denial identities serve the environments seam,
 * which is built before the run's support.
 *
 * <p>Split out of {@link ContainerRunTermination}, whose remaining half writes the run's terminal
 * boundary — sweep, complete, park, abort, keep. The two halves face opposite directions across the
 * same branch, and this one owns what that makes it responsible for: where the tip comes from, the
 * read cap every factory-authored file is read under, and — the decision that gives the split its
 * point — which read failures are legal branch shapes and which are faults. A caller of {@link
 * #readStateOrInitial} needs that policy to be one class's answer, not a {@code catch} clause
 * buried among lifecycle writes.
 */
final class ContainerTipReader {

    private static final Logger log = LoggerFactory.getLogger(ContainerTipReader.class);

    /** Factory-authored state files are small; a 1&nbsp;MiB read cap is generous (NFR-S3). */
    private static final long FILE_READ_CAP = 1L << 20;

    private final GitObjects gitObjects;
    private final FactoryRegisterRead register;
    private final SnapshotTipCheck tips;
    private final Path cloneDir;
    private final String taskId;

    ContainerTipReader(GitProcessRunner runner, Path cloneDir, String taskId, GitObjects gitObjects) {
        this.gitObjects = gitObjects;
        this.register = new FactoryRegisterRead(runner);
        this.tips = new SnapshotTipCheck(runner, cloneDir);
        this.cloneDir = cloneDir;
        this.taskId = taskId;
    }

    /** The snapshot-without-state classifier of resume (FR21, D15): the one recogniser. */
    Optional<PendingVerification> pendingVerification() {
        return tips.inspect(taskId);
    }

    /**
     * The local tip of the task branch, from this mode's native reader — the bare-object {@code
     * resolveRef} (design D3 of fix-lifecycle-push); empty when the branch vanished from under the run.
     */
    Optional<ObjectId> localTip() {
        return gitObjects.resolveRef(TaskBranchRefs.head(taskId));
    }

    /** Reads the last durably committed {@code state.json} at the registered commit as bare objects (FR17). */
    TaskState readFinalState() {
        return StateJsonMapper.fromDto(readStateDto());
    }

    /** The registered commit's {@code state.json} as its wire DTO — the domain state plus what it omits. */
    private StateJsonDto readStateDto() {
        byte[] bytes = gitObjects.readBlob(registered(), EnvelopePaths.STATE_JSON_PATH, FILE_READ_CAP);
        return StateJsonMapper.readDto(UntrustedText.branchDocument(new String(bytes, StandardCharsets.UTF_8)));
    }

    /**
     * The recorded state at the branch tip, or the start state of {@code definition} ({@link
     * TaskState#atStart(PipelineDefinition)}, design D5 of model-task-run-aggregate) when no
     * round ever persisted one — a task killed during its very first round has only the creation
     * commit's {@code task.json} on the branch (FR6).
     *
     * <p>Only an ABSENT state file degrades ({@link MissingObjectException}); one that exists but
     * will not read back — malformed JSON, a blob past the read cap, a branch that vanished
     * mid-run — propagates. "No rounds recorded yet" is a legal branch shape, while "rounds
     * recorded but unreadable" is a fault, and absorbing the fault would silently rewind a task
     * with recorded progress to its first stage and replay work the branch already holds. The host
     * twin {@code HostResumeMechanics#readFinalState} narrows the same way, on {@code
     * NoSuchFileException}, and likewise logs nothing on its legal arm.
     */
    TaskState readStateOrInitial(PipelineDefinition definition) {
        try {
            return readFinalState();
        } catch (MissingObjectException absent) {
            return TaskState.atStart(definition);
        }
    }

    /** Reads the registered commit's {@code task.json} as bare objects — context, outcome, escalation (FR17). */
    TaskRecord readTaskJson() {
        byte[] bytes = gitObjects.readBlob(registered(), EnvelopePaths.TASK_JSON_PATH, FILE_READ_CAP);
        return TaskJsonMapper.fromDto(
                TaskJsonMapper.readDto(UntrustedText.branchDocument(new String(bytes, StandardCharsets.UTF_8))));
    }

    /**
     * The supplier a task's box seam is built with (design D10, D13 of fix-egress-denial-channel):
     * each evaluation is a fresh {@link #recordedIdentities} read of the branch tip and the task's
     * history, evaluated only when the settlement found a box (design D20 of
     * model-task-run-aggregate), so the
     * settlement of the boxes an earlier tenure kept merges their guards' reads against what the
     * tip records at the moment it settles, never a value read earlier.
     */
    static Supplier<Set<DenialIdentity>> recordedDenials(GitProcessRunner runner, Path cloneDir, String taskId) {
        return () -> recordedIdentities(runner, cloneDir, taskId);
    }

    /**
     * The identities of the denials the task records: at the branch tip (FR7 of
     * fix-denial-attribution-durability; FR12 of fix-egress-denial-channel), and in the round
     * records of the task's own history (FR17, design D20 of model-task-run-aggregate), which a
     * return's commit no longer holds at the tip. The shape classification that gates the read, and
     * the merge of the two, belong to {@link TipRecordedDenials}; this method owns only the medium
     * the tip and the history are read through.
     *
     * <p>Best-effort by design: a branch with no envelopes or an unreadable tip yields no
     * identities, and a history that cannot be listed leaves the tip's, so a kept guard's read is
     * merged against less and every finding left reaches the settlement — a duplicate there, never
     * a silence.
     */
    static Set<DenialIdentity> recordedIdentities(GitProcessRunner runner, Path cloneDir, String taskId) {
        try {
            String branchRef = TaskBranchRefs.head(taskId);
            return new TipRecordedDenials()
                    .recorded(
                            RefTipSource.at(runner, cloneDir, taskId, branchRef),
                            TaskStateHistory.of(runner, cloneDir, taskId));
        } catch (RuntimeException e) {
            log.debug("no recorded denial identities read from the branch tip", e);
            return Set.of();
        }
    }

    /** The registered commit the reads above are made at — the register's one reader resolves it. */
    private ObjectId registered() {
        return register.registered(cloneDir, taskId)
                .map(registered -> ObjectId.of(registered.id()))
                .orElseThrow(() -> new IllegalStateException("task branch \"" + TaskIdSanitizer.branchName(taskId)
                        + "\" has no factory register naming its record"));
    }
}
