package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.lease.ClaimLossFlag;
import com.github.oinsio.gnomish.app.port.git.PendingVerification;
import com.github.oinsio.gnomish.app.port.git.RunRound;
import com.github.oinsio.gnomish.app.port.git.TaskGit;
import com.github.oinsio.gnomish.app.project.RegisteredClone;
import com.github.oinsio.gnomish.app.take.FinishTransition;
import com.github.oinsio.gnomish.app.take.ParkTransition;
import com.github.oinsio.gnomish.app.take.RevocationCheckingAttemptPersistence;
import com.github.oinsio.gnomish.app.take.RevocationDetectedException;
import com.github.oinsio.gnomish.app.take.RevocationHandler;
import com.github.oinsio.gnomish.app.take.TakeResult;
import com.github.oinsio.gnomish.app.take.TerminalTransitions;
import com.github.oinsio.gnomish.app.take.TrackerAdvisoryNote;
import com.github.oinsio.gnomish.domain.engine.Engine;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import com.github.oinsio.gnomish.domain.engine.TaskOutcome;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.domain.engine.TrackerWrite;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import java.nio.file.Path;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The shared "run the engine exactly once, no dialog" tail both {@link
 * TakeResumeRunner#resumeWithoutDecision} and {@link TakeResumeRunner#resumeDecided} call
 * into (design D2, D3): assembles the same {@code EnginePorts} bundle manual-run uses via {@link
 * RunAssembly#assemble}, but drives {@link Engine#run} directly instead of {@link
 * RunnerOutcomeLoop} — {@code take} must behave identically with or without a TTY (design D12),
 * so no in-run console dialog is ever opened for {@code Escalated}/{@code Paused}.
 *
 * <p>{@link Engine#run} returns {@code Aborted} as a plain value, never as a thrown exception
 * ({@link AbortedException} is a {@link RunnerOutcomeLoop}-only wrapper decision; every arm of the
 * engine's exhaustive switch returns a value), routed to the infrastructure-abort protocol with
 * fresh {@link com.github.oinsio.gnomish.app.port.tracker.AbortFacts} for the K-fuse decision.
 *
 * <p>A revocation is detected by querying {@link RevocationCheckingAttemptPersistence#revocation()}
 * right after {@link Engine#run} returns — NOT by catching {@link RevocationDetectedException},
 * which {@code AttemptJournal#commit} inside the engine turns into a {@code TaskOutcome.Aborted}
 * (like any {@code RuntimeException} from {@code persist}). So the revocation is consulted first,
 * whatever {@link TaskOutcome} came back, and the normal dispatch below applies only when it is
 * empty; otherwise {@link RevocationHandler} runs its own salvage/push protocol and {@link
 * GitOutcomeRecorder#recordAndCleanUp} is deliberately NOT called (FR15: revocation leaves the
 * tracker state and cleanup untouched).
 *
 * <p>Kept in sync with {@link TakeContainerEngineExecution}: both drive one engine run per claim
 * through the same {@code RunAssembly.assemble} contract, and in particular both hand it the
 * task's <em>law binding</em> — the repository and the commit its {@code .gnomish/} law and
 * external-check pin are read from (design D12 of add-base-ref-resolution) — as a constructor
 * argument taken from the claim, never derived per medium. A binding that changes on one side and
 * not the other would make the same task read different law in host and container mode. Both end
 * on the same terminal path: the slot's {@link TakeOutcomeDispatch}, which carries the
 * terminal-write retry derived from the slot's time equipment and the slot's abort fuse (design D22 of
 * supervise-daemon-loops-and-embed-dashboard); each twin only builds its {@link
 * TerminalTransitions} from its own park and finish closures, so neither can retry or abort a
 * terminal write differently from the other. Both announce an arbiter's decision through one {@link
 * TrackerAdvisoryNote} over the claimed task and the factory clone (D9 of add-decision-arbiter).
 *
 * <p>Implements FR9, FR12, D2, D3 of add-tracker-port; FR9 of add-project-registry; FR18, FR22 of
 * supervise-daemon-loops-and-embed-dashboard.
 *
 * @param assembly builds the {@code EnginePorts} bundle for the run; never null
 * @param git the task-git capability set: the run's repository and round persistence, the
 *     revocation protocol's best-effort push, and salvage plus terminal cleanup; never null
 * @param registeredClone the registered clone the task's lifecycle repository is rooted at; its worktree
 *     folder holds the task's worktree (FR9 of add-project-registry); never null
 * @param dispatch the slot's outcome dispatch ({@link SlotWiring#outcomeDispatch()}): the
 *     infrastructure-abort protocol applied when the engine returns {@code Aborted}, and the slot's
 *     terminal-write retry every park and finish runs under; never null
 * @param credentialEnvVarsToScrub the active tracker adapter's declared credential
 *     environment variable names (design D17, NFR-S1 of add-tracker-port), threaded into
 *     {@link RunAssembly#assemble}; never null
 * @param claimLossFlag the per-run heartbeat claim-loss flag consulted at each round boundary by
 *     {@link RevocationCheckingAttemptPersistence} in addition to its {@code fetchTask} check
 *     (FR8, design D7 of add-claim-heartbeat): a set flag means a beat already proved the claim
 *     gone, so the boundary reacts as a revocation; never null (an empty flag never trips)
 * @param lawBinding which repository and tree this task's pipeline law and external-check pin
 *     are read from (FR11, design D12 of add-base-ref-resolution) — the project clone the task
 *     worktree was materialized under, at the task's own base commit once base resolution
 *     supplies one and at the clone's checkout until then; never the gnome's worktree
 */
record TakeEngineExecution(
        RunAssembly assembly,
        TaskGit git,
        RegisteredClone registeredClone,
        TakeOutcomeDispatch dispatch,
        List<String> credentialEnvVarsToScrub,
        ClaimLossFlag claimLossFlag,
        LawBinding lawBinding) {

    /**
     * Runs the engine exactly once against {@code context}/{@code state}, its round persistence
     * wrapped with {@link RevocationCheckingAttemptPersistence}, and records the terminal outcome
     * through {@link GitOutcomeRecorder} — a revoked run's cleanup is {@link RevocationHandler}'s, an
     * aborted run's tracker protocol the {@code AbortHandler}'s. Every other outcome reaches a real
     * tracker call by an exhaustive switch: a fresh {@code Escalated} is parked through {@link
     * TakeEscalationExit} (task 5.8, FR13, D12), a fresh {@code Completed} finished through {@link
     * TakeFinishReport} (task 5.11, FR18, D11), and a fresh {@code Paused} parked as {@code
     * AwaitingHuman(CHECKPOINT)} through {@link TakePauseExit} (FR13, FR18, D12) — so a manual
     * checkpoint exiting with code 11 leaves the task {@code AwaitingHuman}, not stuck {@code Working}.
     *
     * <p>Implements FR9, FR12, FR13, FR18, D2, D3, D11, D12 of add-tracker-port.
     *
     * @param order the take order the run executes: the pipeline it advances through (the task's
     *     own law on a fresh claim, design D6 of introduce-take-order), and the tracker, task and
     *     instance identities for the revocation check and the terminal write; never null
     * @param bootstrap the located/materialized bundle the worktree and taskId are read from
     * @param context the task context to run with — the caller's choice of original or
     *     decision-appended context
     * @param state the state to run with — the caller's choice of unchanged or attempt-reset state
     * @param pending the interrupted verification the resume path found, passed in by that path —
     *     never read again here (design D22 of migrate-verify-to-executor-contract); {@code null} on a
     *     fresh claim and on a resume that starts from a closed round
     * @return the {@link TakeResult} the terminal outcome maps to
     */
    TakeResult run(
            TakeOrder order,
            ResumeBootstrap bootstrap,
            TaskContext context,
            TaskState state,
            @Nullable PendingVerification pending) {
        PipelineDefinition definition = order.run().definition();
        Path worktree = bootstrap.worktreePath();
        String taskId = bootstrap.taskId();
        // The task's repository is the one its law is bound to (D12): the binding owns that root.
        Path cloneDir = lawBinding.repositoryRoot();
        var taskRepository = git.store().taskRepository(registeredClone);
        // The run's one round cell (design D22 of migrate-verify-to-executor-contract), built before
        // both its readers: the persistence below and the host-git decoration the assembly attaches.
        var run = RunRound.of(cloneDir, pending);
        var delegate = git.store().attemptPersistence(worktree, taskId, run.rounds());
        var persistence = new RevocationCheckingAttemptPersistence(
                delegate, order.tracker(), order.ref(), order.instanceId(), claimLossFlag, git.epochs());
        var workspace = assembly.workspaceAt(worktree);
        // D5 of define-executor-contract: the describe preflight over the rounds' worktree, before the
        // engine; every failure parks the task as an invalid law does. The law opens here, once (D8).
        var law = assembly.openLaw(lawBinding);
        var described =
                assembly.describe(order.run(), new DescribeMedium.Host(worktree), credentialEnvVarsToScrub, law);
        if (described instanceof LawDescription.Refused(var errors)) {
            return TaskTierLaw.parkUndescribed(lawBinding, errors, order, state);
        }
        // The one take attachment point of the mid-round push (D3 of wire-host-mid-round-push) and the
        // decision log with its advisory note (D7, D9 of add-decision-arbiter): fresh and resume funnel here.
        var note = new TrackerAdvisoryNote(order.tracker(), order.ref(), git.store(), cloneDir);
        var assembled = assembly.withHostGitPush(git.midRoundPush(), run)
                .withDecisionLog(taskRepository, note)
                .assemble(order.run(), context, state, persistence, credentialEnvVarsToScrub, (DescribedLaw) described);

        TaskOutcome outcome = new Engine().run(definition, context, state, workspace, assembled.ports());

        var revocation = persistence.revocation();
        if (revocation.isPresent()) {
            RevocationDetectedException revoked = revocation.get();
            var handler = new RevocationHandler(order.tracker(), git.worktrees(), git.branches());
            return handler.handle(
                    order.ref(),
                    taskId,
                    outcome.finalState(),
                    worktree,
                    RevocationDetectedException.reasonFor(revoked));
        }

        // An Aborted run has no intent→effect→receipt sequence to drive: its tracker write is
        // best-effort and carries no marker, so the whole record-then-dispose pairing runs here as
        // it always has. A park and a completion instead hand their durable steps to the protocol
        // below, which owns the order they run in (FR10, design D5 of harden-task-branch-contract).
        if (outcome instanceof TaskOutcome.Aborted) {
            GitOutcomeRecorder.recordAndCleanUp(git, taskRepository, cloneDir, worktree, taskId, outcome);
        }

        // The park's durable intent: the outcome commit carrying the pending marker, then the
        // delivery fence (FR4, FR5 of fix-lifecycle-push) — the commit must be on origin BEFORE the
        // tracker announces the park to every instance, or a reconcile-on-resume from another
        // machine reads stale state. Verify, push, one bounded re-attempt; if that still fails the
        // park proceeds carrying a note instead of blocking. The receipt clears the marker once the
        // park lands; a give-up leaves it set for reconcile-on-resume.
        var park = new ParkTransition.Fresh(
                () -> {
                    GitOutcomeRecorder.recordIntent(git, taskRepository, cloneDir, taskId, outcome, TrackerWrite.OWED);
                    return git.branches().fenceParkDelivery(cloneDir, taskId);
                },
                // A park keeps its worktree by definition (FR6 of add-git-workflow), so the
                // sequence has no destructive step at all — only the receipt.
                () -> taskRepository.confirmTerminalWrite(taskId));
        // The completion's durable intent is its outcome commit; the cleanup commit that strips
        // .gnomish-task/ from the tip — and the worktree disposal behind it — is the destructive
        // last step, run only once the tracker finish has landed (FR9, FR10), through the one
        // delivered cleanup every path cleans through (FR4 of fix-terminal-receipt-convergence).
        var finish = new FinishTransition.Fresh(
                () -> GitOutcomeRecorder.recordIntent(
                        git, taskRepository, cloneDir, taskId, outcome, TrackerWrite.OWED),
                () -> DeliveredCleanup.host(git, registeredClone).cleanUp(cloneDir, bootstrap.branch()));

        // The exits read the context the run ended with off the outcome (D15 of add-decision-arbiter).
        return dispatch.dispatch(outcome, bootstrap.branchName(), order, new TerminalTransitions(park, finish));
    }
}
