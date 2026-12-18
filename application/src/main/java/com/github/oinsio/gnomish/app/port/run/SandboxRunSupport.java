package com.github.oinsio.gnomish.app.port.run;

import com.github.oinsio.gnomish.app.port.git.PendingVerification;
import com.github.oinsio.gnomish.app.port.git.RevocationLeftovers;
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore;
import com.github.oinsio.gnomish.app.port.git.TaskRecord;
import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.domain.engine.TaskOutcome;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.domain.engine.TrackerWrite;
import com.github.oinsio.gnomish.domain.engine.port.AttemptPersistence;
import com.github.oinsio.gnomish.domain.engine.port.Workspace;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.sandbox.EnvironmentLaw;
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Everything a sandboxed run's use cases ask of the box its task lives in, as one capability set
 * (FR3, FR5, FR6, FR12, FR21, FR25 of add-sandbox-core). The container runners drive a task through
 * its lifecycle — create a box, run rounds, salvage, settle a terminal boundary — without
 * naming Docker, the git subprocess, or the bare-object reader that realize any of it.
 *
 * <p>The single realization is the container support bundle in the composition root, built per run
 * once the task branch exists (task 4.4 of split-into-modules, FR12b, D12). Every operation that may
 * create a box takes the run's law as an argument (D8 as amended 2026-12-04 of
 * harden-verification-integrity).
 *
 * <p>Implements FR12b of split-into-modules; FR3, FR5, FR6, FR12, FR21, FR25 of add-sandbox-core.
 */
public interface SandboxRunSupport {

    /**
     * The task-lifecycle store the run creates, decides, and records outcomes through — the
     * lifecycle extension, since the delivered cleanup writes its cleanup commit through it (FR4 of
     * fix-terminal-receipt-convergence).
     */
    TaskLifecycleStore taskRepository();

    /** The persistence rounds commit through: strict in-box commits with a best-effort push (FR5, FR21, FR22). */
    AttemptPersistence persistence();

    /**
     * The adapter bundle the run assembly swaps in for the host defaults.
     *
     * @param pendingVerification an interrupted verification to consume without an agent re-run
     *     (FR21), or {@code null} when the resume found none
     * @param law the run's opened law, sealed into every box the pieces' sources create (D8 as amended)
     */
    SandboxRunPieces pieces(@Nullable PendingVerification pendingVerification, EnvironmentLaw law);

    /** The engine workspace of a sandboxed run: the attempt-commit ref, never a host path (D15). */
    Workspace workspace();

    /**
     * The interrupted verification sitting unrecorded at the task branch tip, if any (FR21, D15).
     *
     * @return the pending verification, or empty when the tip is not a snapshot commit
     */
    Optional<PendingVerification> pendingVerification();

    /**
     * The task's first box, made live before the engine (FR6; design D22 of add-sandbox-base-image):
     * the round box of the round about to open, created at the branch tip — the token that round
     * will hold — and never one entered again (design D11, D12 of harden-verification-integrity).
     * A fresh run asks for it before the engine ({@code FirstBoxStep}), so an operator precondition
     * refusal ends the run with its typed result; the describe preflight runs a declared program
     * executor in it (design D5 of define-executor-contract). The first round then gets the same
     * box, so nothing is materialized twice; should the tip move before the round opens, the round
     * gets a box of its own and this one, which ran no round, is disposed.
     *
     * <p>Implements FR6 of add-sandbox-core; FR4, FR13 of define-executor-contract; FR1, FR8 of
     * harden-verification-integrity.
     *
     * @param law the run's opened law, sealed into the box if this call creates it; never null
     * @return the live environment; never null
     */
    TaskExecutionEnvironment firstBox(EnvironmentLaw law);

    /**
     * Settles the round boxes an earlier tenure of the task left, each found by its stamp (design D20
     * of harden-verification-integrity): a container still running is stopped first, the guard read
     * once from the recorded cursor, the interrupted round's uncommitted leftovers committed as-is
     * and unrecorded (FR6) in a salvage helper over the box's volume — never in the old box — and
     * harvested, and then helper and box are disposed. A harvested salvage commit is a closing
     * commit: it becomes the task's factory register and is pushed with the branch in one atomic push
     * (design D13 of tighten-spec-contract). No live box is needed or made.
     */
    void salvageLeftovers(String taskId);

    /**
     * {@link #salvageLeftovers} without the salvage: over an interrupted verification the leftovers
     * are what the killed checks wrote (design D22 of migrate-verify-to-executor-contract), so each box
     * an earlier tenure left is stopped, its guard read, and disposed with its leftovers — the next
     * box is created from the branch, at the registered commit, as the host's discarded worktree is.
     *
     * <p>No commit lands on such a register (design D16 of fix-egress-denial-channel): the denials
     * the kept guards held that no record reports are reported in one coded line and, over a
     * verifiable interrupted verification, returned for the resumed round to carry as its own.
     *
     * @return the denials the resumed verification takes; empty over a pending round, or when no
     *     guard held one to record; never null
     */
    List<Denial> releaseLeftovers();

    /**
     * Disposes a kept environment left by a previous instance ({@code --discard-work}, FR6). A kept
     * guard holding denials no record reports is read first and its denials recorded by a denials
     * commit before its box goes (design D16 of fix-egress-denial-channel); a commit that cannot land
     * propagates and leaves the box kept.
     */
    void disposeExistingEnvironment();

    /**
     * Runs one startup pass of the ownership-based sweep-lifecycle policy over this project's
     * labelled objects (FR6, FR7 of add-serve-sandbox-lifecycle) — no longer the name-snapshot
     * pruning this method carried before (FR11, NFR-R2 of add-sandbox-core, removed with the
     * {@code sweep(liveKeys)} contract).
     *
     * <p>A one-shot run holds no claim and no tracker, so the pass evaluates with no ownership
     * verdict: {@code tracked} objects of other tasks degrade to skipped-no-verdict and
     * are never touched, while this run's own {@code mode=manual} objects are governed by age
     * alone. Hygiene, not the task — a missing Docker runtime or any other failure of the pass is
     * logged and swallowed, never a failed run.
     */
    void sweepOrphans();

    /**
     * Completed terminal boundary (D19): dispose the box, then record the {@code Completed} outcome
     * commit — the durable intent of the completion sequence. The cleanup commit is NOT part of it:
     * it is the destructive last step, run through {@link #finishCleanup()} once the terminal
     * tracker write has landed (FR10 of harden-task-branch-contract). A run with no tracker to write
     * to calls the two back to back.
     * @param completed the run's completion, recorded whole (D15 of add-decision-arbiter); never null
     */
    void completeAndDispose(TaskOutcome.Completed completed);

    /**
     * The {@code Completed} cleanup commit, removing {@code .gnomish-task/} from the branch tip —
     * the destructive last step of the completion sequence, built factory-side from bare objects
     * with no live box required (FR15, D19 of add-sandbox-core; FR10 of
     * harden-task-branch-contract). Idempotent: an already-cleaned tip is left alone.
     */
    void finishCleanup();

    /**
     * Clears the branch's durable "terminal write pending" marker once the outcome's tracker write
     * has confirmed (FR10 of harden-task-branch-contract) — the container twin of the host park's
     * receipt, so a container park settles instead of reading as orphaned on every later resume.
     */
    void confirmTerminalWrite();

    /** Aborted terminal boundary (D19): record on the last harvested tip; the box is kept as evidence. */
    void recordAborted(TaskOutcome.Aborted outcome);

    /** Keep semantics for a run that ended without disposing: stop the box, retain volume and network. */
    void keepStopped();

    /**
     * Records a park ({@code Escalated} or {@code Paused}) on the task branch, factory-side over bare
     * objects. From {@code take} ({@link TrackerWrite#OWED}) the record carries the durable
     * "terminal write pending" marker — the park's intent, written before the tracker write it
     * precedes (FR10, design D12 of harden-task-branch-contract); from a manual {@code run} ({@link
     * TrackerWrite#NONE}) no write follows, so it carries none (design D8 of make-run-headless).
     *
     * <p>Before this existed a container park recorded nothing at all, so the human's escalation
     * answer was read against a branch with no park on it and every return re-parked the task. The
     * kept box is stopped by then, so this commit is the last factory-side commit until that box is
     * disposed (FR17 of harden-task-branch-contract).
     *
     * @param outcome the park to record; {@code Escalated} or {@code Paused}
     * @param trackerWrite whether a tracker write follows the record; never null
     */
    void recordPark(TaskOutcome outcome, TrackerWrite trackerWrite);

    /** The last durably committed state on the task branch (FR17). */
    TaskState readFinalState();

    /**
     * The recorded state at the branch tip, or the start state of {@code definition} ({@link
     * TaskState#atStart(PipelineDefinition)}, design D5 of model-task-run-aggregate) when no round
     * ever persisted one — a task killed during its very first round has only the creation commit
     * (FR6).
     */
    TaskState readStateOrInitial(PipelineDefinition definition);

    /**
     * The task record at the branch tip — context, outcome, escalation (FR17).
     *
     * @throws com.github.oinsio.gnomish.gitobjects.MissingObjectException when the tip carries no
     *     {@code .gnomish-task/task.json} at all: the shape a {@code Completed} cleanup commit
     *     leaves behind (FR15 of add-git-workflow), which a resume reads as delivered-and-cleaned
     *     rather than as a fault (design D8 of add-serve-sandbox-lifecycle)
     */
    TaskRecord readTaskJson();

    /**
     * Runs the tracker-take revocation salvage protocol (FR15 of add-tracker-port; FR1 of
     * add-serve-sandbox-lifecycle): settles the uncommitted round leftovers through the one
     * no-salvage rule ({@code NoSalvageOverVerification}: committed in the run's own live box — the
     * box this tenure created and still holds, never a kept one, which only a resume reaches (design
     * D20 of harden-verification-integrity) — or kept in that box, out of every commit, when the
     * register names a snapshot or a pending commit whose verification the revocation interrupted —
     * design D22 of migrate-verify-to-executor-contract), then
     * best-effort pushes the task branch with its factory register, which a harvested salvage
     * commit moved (design D13 of tighten-spec-contract) — the sandboxed equivalent of {@code
     * TaskSalvage#salvage} followed by {@code TaskBranchGit#pushClosingBestEffort}, folded into one
     * method because a sandboxed run has no worktree path for those host-shaped ports to push
     * from. The box itself is left exactly as the claim loss found it — running or not — so the
     * next sweep tick classifies it unowned and stops it (design D3); this method disposes
     * nothing.
     *
     * <p>A salvage that meets content breaking the gnome range rule is answered, not thrown: the
     * claim is already lost, so the caller posts the stop note naming the violation and releases,
     * and writes no park (design D28 rule 4 of harden-verification-integrity, the revocation-stop
     * exception). Nothing landed, and the box stays for the next holder's resume.
     *
     * @param taskId the task being salvaged, for error context; never blank
     * @return what became of the leftovers — salvaged, kept out over an interrupted verification, or
     *     refused by the gnome range rule with the violation's sentence; never null
     */
    RevocationLeftovers revocationSalvageAndPush(String taskId);
}
