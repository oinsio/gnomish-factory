package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper;
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper;
import com.github.oinsio.gnomish.app.port.git.BranchLocation;
import com.github.oinsio.gnomish.app.port.git.BranchLocationRefusedException;
import com.github.oinsio.gnomish.app.port.git.BranchLocationUnavailableException;
import com.github.oinsio.gnomish.app.port.git.BranchUndeliveredException;
import com.github.oinsio.gnomish.app.port.git.DeliveredBranchState;
import com.github.oinsio.gnomish.app.port.git.DeliveredRecord;
import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException;
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent;
import com.github.oinsio.gnomish.app.port.git.TaskRecord;
import com.github.oinsio.gnomish.domain.branch.BranchShapeClassifier;
import com.github.oinsio.gnomish.domain.branch.EnvelopePaths;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;

/**
 * Recovers a delivered task's pre-cleanup {@code .gnomish-task/} state from branch history, for the
 * reconcile-on-resume path (FR10, D10, NFR-C1 of add-claim-heartbeat). On {@code Completed}, the
 * outcome record ({@link GitTaskRepository#apply} with an {@code End}) writes the {@code Completed}
 * {@code task.json} in one commit and
 * then a follow-up cleanup commit removes {@code .gnomish-task/} from the tip ({@link
 * GitObjectsTerminalCommits#cleanUp}; FR15 of add-git-workflow) — so a delivered branch whose
 * tracker finish never landed carries no live state at its tip, only in history (M4 of
 * add-git-workflow). This reader reads the delivered {@link
 * com.github.oinsio.gnomish.domain.engine.TaskContext} and final {@link TaskState} from the
 * {@code Completed} commit, so the reconcile can post the deferred finish faithfully from the
 * branch's own recorded outcome rather than fabricating one.
 *
 * <p>Branch lookup is delegated verbatim to {@link TaskBranchLocator} (local -> remote-tracking ->
 * narrow fetch -> not found), exactly as {@link BranchStateReader} does: the lookup's touchpoint
 * fetch carries the task's factory register with the branch (design D13 of tighten-spec-contract).
 *
 * <p>Which revision the files are read at is the register's, never the tip's (FR6, design D5 of
 * fix-envelope-medium; design D13 of tighten-spec-contract): the registered commit itself when it
 * still carries the envelope — a {@code CompletedUncleaned} branch — and otherwise, when the
 * registered commit is the cleanup commit, the {@code Completed} commit the cleanup was written on.
 * A {@code Completed} envelope the gnome committed above the register, or a cleanup subject it
 * wrote, is never read. See {@link FactoryRegisterRead#envelopeRevision}.
 *
 * <p>Every revision-scoped read below passes {@link GitReadGate#answered}, so this reader can tell
 * "the delivered commit does not carry the files" from "the question was not answered": an
 * interrupted or timed-out {@code git show} surfaces as unavailability instead of as a missing
 * state file.
 *
 * <p>A file that is there and cannot be read is an answer, not an exception: {@link
 * DeliveredRecord.Unreadable} with the shape the classifier names for it, mapped by the function
 * the tip read uses ({@link BranchTipFactsReader}), so the record's consumers park or refuse with
 * the diagnosis instead of crashing (design D3 as amended 2026-12-20 of model-task-run-aggregate).
 *
 * <p>Implements FR10 of add-claim-heartbeat; FR6 of fix-envelope-medium; FR13, NFR-S2 of
 * tighten-spec-contract; FR20 of harden-verification-integrity; NFR-R2, UX2 of
 * model-task-run-aggregate; FR9, FR15 of fix-torn-pair-read.
 */
public final class DeliveredBranchReader {

    private static final String TASK_JSON_PATH = EnvelopePaths.TASK_JSON_PATH;
    private static final String STATE_JSON_PATH = EnvelopePaths.STATE_JSON_PATH;

    private final GitRunner runner;
    private final TaskBranchLocator locator;
    private final FactoryRegisterRead register;

    /**
     * @param runner the git subprocess seam; never null
     * @param retry the infrastructure budget the branch lookup is re-attempted under, the
     *     composition root's own (FR18 of supervise-daemon-loops-and-embed-dashboard); never null
     */
    public DeliveredBranchReader(GitRunner runner, GitInfrastructureRetry retry) {
        this.runner = runner;
        this.locator = new TaskBranchLocator(runner, retry);
        this.register = new FactoryRegisterRead(runner);
    }

    /**
     * Reads the delivered {@code task.json}/{@code state.json} of the task branch for {@code taskId}
     * from the {@code Completed} commit its history records.
     *
     * <p>Implements FR10 of add-claim-heartbeat.
     *
     * @param cloneDir the working directory of the existing git clone (the {@code --dir} target)
     * @param taskId the tracker's original taskId
     * @return the recovered delivered context and final state, or the shape of the file of the
     *     {@code Completed} commit that could not be read: a version the gate refuses, or a document
     *     that does not parse, bind or map (design D3 as amended 2026-12-20 of
     *     model-task-run-aggregate)
     * @throws GitTaskRepositoryException if no branch exists anywhere for {@code taskId}
     * @throws BranchLocationUnavailableException if origin could not be asked whether the branch
     *     exists — unavailability is never reported as absence (FR6 of
     *     harden-task-branch-contract)
     * @throws BranchUndeliveredException if origin carries the branch and the fetch did not deliver it
     *     (FR15 of fix-torn-pair-read)
     * @throws com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException if a {@code git
     *     show} of the delivered commit did not run to its own exit, so its capture is not a fact
     *     about that revision
     * @throws BranchStateFileMissingException if no delivered commit can be located, or the
     *     located one does not carry the state files
     */
    public DeliveredRecord read(Path cloneDir, String taskId) {
        RegisteredCommit delivered = resolveDeliveredRef(cloneDir, taskId);
        // A file the commit does not carry, or a show that did not run to its own exit, throws from
        // show(), outside the guards: only a file that is there and cannot be read is an answer.
        UntrustedText taskJson = show(cloneDir, delivered, TASK_JSON_PATH);
        TaskRecord content;
        try {
            content = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(taskJson));
        } catch (RuntimeException fault) {
            return unreadable(EnvelopePaths.TASK_FILE, fault);
        }
        UntrustedText stateJson = show(cloneDir, delivered, STATE_JSON_PATH);
        TaskState finalState;
        try {
            finalState = StateJsonMapper.fromDto(StateJsonMapper.readDto(stateJson));
        } catch (RuntimeException fault) {
            return unreadable(EnvelopePaths.STATE_FILE, fault);
        }
        return new DeliveredRecord.Read(new DeliveredBranchState(content.context(), finalState));
    }

    /**
     * The file that could not be read, named through the tip read's fault mapping and the
     * classifier's naming of the file: shared, never copied, so the diagnosis is the one {@code
     * gnomish status} gives a tip whose file is the same (design D3 as amended 2026-12-20 of
     * model-task-run-aggregate).
     */
    private static DeliveredRecord unreadable(String fileName, RuntimeException fault) {
        return new DeliveredRecord.Unreadable(
                Objects.requireNonNull(BranchShapeClassifier.faultOf(fileName, BranchTipFactsReader.faultOf(fault))));
    }

    private RegisteredCommit resolveDeliveredRef(Path cloneDir, String taskId) {
        BranchLocation location = locator.locate(cloneDir, taskId);
        return switch (location) {
            case BranchLocation.Local(String ref) -> deliveredBy(cloneDir, ref, register.registered(cloneDir, taskId));
            // The register the location carries, never a later read of it by name (design D8 of
            // fix-torn-pair-read).
            case BranchLocation.RemoteTracking(BranchLocation.OriginRead.Observed seen) ->
                deliveredBy(cloneDir, seen.tip(), FactoryRegisterRead.observedRegister(seen));
            // The delivery read decides a tracker write, so an earlier copy decides nothing
            // (design D24 of harden-verification-integrity).
            case BranchLocation.RemoteTracking(BranchLocation.OriginRead.Unobserved(String _, var why)) ->
                throw new BranchLocationUnavailableException(taskId, why);
            case BranchLocation.RemoteTracking(BranchLocation.OriginRead.Undelivered(String _, var why)) ->
                throw new BranchUndeliveredException(taskId, why);
            case BranchLocation.Unavailable(UntrustedText reason) ->
                throw new BranchLocationUnavailableException(taskId, reason);
            case BranchLocation.Undelivered(UntrustedText reason) ->
                throw new BranchUndeliveredException(taskId, reason);
            case BranchLocation.Refused(UntrustedText report) ->
                throw new BranchLocationRefusedException(taskId, report);
            case BranchLocation.NotFound ignored ->
                throw new GitTaskRepositoryException(
                        taskId,
                        TaskLifecycleEvent.COMPLETED,
                        "locating delivered branch",
                        UntrustedText.factory("no branch found to reconcile a deferred finish from"));
        };
    }

    /** The commit to read the envelope at; {@code tip} only names the branch in a failure. */
    private RegisteredCommit deliveredBy(Path cloneDir, String tip, Optional<RegisteredCommit> registered) {
        RegisteredCommit commit = registered.orElseThrow(() -> new BranchStateFileMissingException(
                tip, TASK_JSON_PATH, UntrustedText.factory("no factory register names a commit of this task")));
        return register.envelopeRevision(cloneDir, commit);
    }

    private UntrustedText show(Path cloneDir, RegisteredCommit commit, String filePath) {
        String ref = commit.id();
        // GitReadGate.answered: an interrupted or timed-out `git show` would otherwise read as
        // "the delivered commit carries no state files", turning unavailability into a missing-file
        // verdict the reconcile cannot tell from a genuinely stateless commit.
        GitCommandResult result = GitReadGate.answered(ref, "show", runner.run(cloneDir, "show", ref + ":" + filePath));
        if (result.exitCode() != 0) {
            throw new BranchStateFileMissingException(ref, filePath, result.stderr());
        }
        return result.stdout();
    }
}
