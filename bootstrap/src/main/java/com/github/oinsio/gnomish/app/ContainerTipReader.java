package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.adapter.git.FactoryRegisterRead;
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner;
import com.github.oinsio.gnomish.adapter.git.RefTipSource;
import com.github.oinsio.gnomish.adapter.git.SnapshotTipCheck;
import com.github.oinsio.gnomish.adapter.git.TaskBranchRefs;
import com.github.oinsio.gnomish.adapter.git.TaskStateHistory;
import com.github.oinsio.gnomish.adapter.git.TipRecordedDenials;
import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper;
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper;
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer;
import com.github.oinsio.gnomish.app.port.git.PendingVerification;
import com.github.oinsio.gnomish.app.port.git.RecordedTask;
import com.github.oinsio.gnomish.app.port.git.TaskRecord;
import com.github.oinsio.gnomish.domain.branch.EnvelopePaths;
import com.github.oinsio.gnomish.domain.engine.DenialIdentity;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.gitobjects.GitObjects;
import com.github.oinsio.gnomish.gitobjects.GitObjectsException;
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
 * #readRecordedTask} needs that policy to be one class's answer, not a {@code catch} clause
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

    ContainerTipReader(
            FactoryRegisterRead register, SnapshotTipCheck tips, GitObjects gitObjects, Path cloneDir, String taskId) {
        this.gitObjects = gitObjects;
        this.register = register;
        this.tips = tips;
        this.cloneDir = cloneDir;
        this.taskId = taskId;
    }

    /** The snapshot-without-state classifier of resume (FR21, D15): the one recogniser. */
    Optional<PendingVerification> pendingVerification() {
        return tips.inspect(taskId);
    }

    /**
     * The local tip of the task branch, from this mode's native reader, the bare-object {@link
     * GitObjects#ref} (design D3 of fix-lifecycle-push). It is empty only when git reported the branch
     * as missing, which means that it vanished from under the run.
     *
     * @throws com.github.oinsio.gnomish.gitobjects.GitObjectsException if the branch could not be read
     *     (FR12 of fix-torn-pair-read)
     */
    Optional<ObjectId> localTip() {
        return gitObjects.ref(TaskBranchRefs.head(taskId));
    }

    /**
     * Both documents of the task at one registered commit (FR17; design D7 of fix-torn-pair-read): the
     * register is found once, so a closing commit that lands meanwhile changes neither. A commit with
     * no {@code task.json} throws {@link MissingObjectException}, the shape of a delivered branch.
     *
     * <p>A commit with no {@code state.json} answers no state: a legal branch shape (FR6). One that
     * carries the file and will not give it back is a fault, whatever is wrong with it: a lost object, a
     * blob past the read cap, malformed JSON. Absorbing the fault would silently rewind a task with
     * recorded progress to its first stage and replay work the branch already holds. The host twin is
     * {@code GitTaskStore#readRecordedTask}.
     *
     * @throws GitObjectsException if git could not read a {@code state.json} the commit carries
     */
    RecordedTask readRecordedTask() {
        ObjectId registered = registered();
        TaskRecord record =
                TaskJsonMapper.fromDto(TaskJsonMapper.readDto(document(registered, EnvelopePaths.TASK_JSON_PATH)));
        return new RecordedTask(record, stateOf(registered));
    }

    private Optional<TaskState> stateOf(ObjectId registered) {
        try {
            return Optional.of(stateAt(registered));
        } catch (MissingObjectException unread) {
            boolean carried = gitObjects.listTree(registered, EnvelopePaths.DIR_NAME).stream()
                    .anyMatch(entry -> entry.name().equals(EnvelopePaths.STATE_FILE));
            if (carried) {
                // Never the missing-object type: a resume reads that one as a delivered branch.
                throw new GitObjectsException("the registered commit carries a state git cannot read", unread);
            }
            return Optional.empty();
        }
    }

    /** The last durably committed {@code state.json} alone, for the end of a run that has just committed it (FR17). */
    TaskState readFinalState() {
        return stateAt(registered());
    }

    private TaskState stateAt(ObjectId registered) {
        return StateJsonMapper.fromDto(StateJsonMapper.readDto(document(registered, EnvelopePaths.STATE_JSON_PATH)));
    }

    private UntrustedText document(ObjectId registered, String path) {
        byte[] bytes = gitObjects.readBlob(registered, path, FILE_READ_CAP);
        return UntrustedText.branchDocument(new String(bytes, StandardCharsets.UTF_8));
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
