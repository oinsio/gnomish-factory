package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.git.TaskIdSanitizer;
import com.github.oinsio.gnomish.app.lease.ClaimLossFlag;
import com.github.oinsio.gnomish.app.port.TrackerWrite;
import com.github.oinsio.gnomish.app.port.git.LocalTaskBranch;
import com.github.oinsio.gnomish.app.port.git.ParkDeliveryVerdict;
import com.github.oinsio.gnomish.app.port.git.PendingVerification;
import com.github.oinsio.gnomish.app.port.git.TaskBranchGit;
import com.github.oinsio.gnomish.app.port.run.SandboxRunSupport;
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource;
import com.github.oinsio.gnomish.app.take.FinishTransition;
import com.github.oinsio.gnomish.app.take.ParkTransition;
import com.github.oinsio.gnomish.app.take.RevocationCheckingAttemptPersistence;
import com.github.oinsio.gnomish.app.take.RevocationDetectedException;
import com.github.oinsio.gnomish.app.take.RevocationStopNote;
import com.github.oinsio.gnomish.app.take.TakeResult;
import com.github.oinsio.gnomish.app.take.TerminalTransitions;
import com.github.oinsio.gnomish.domain.engine.Engine;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import com.github.oinsio.gnomish.domain.engine.TaskOutcome;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The container-mode counterpart of {@link TakeEngineExecution} (FR1 of add-serve-sandbox-
 * lifecycle): runs the engine exactly once against a {@link SandboxRunSupport} bundle instead of
 * a host worktree, and settles the D19 terminal boundary itself. {@code take} drives {@link
 * Engine#run} directly (no {@code RunnerOutcomeLoop}, mirroring {@link TakeEngineExecution}'s own
 * reasoning: identical behavior with or without a TTY), so unlike {@link ContainerTerminalDrive}
 * — which leans on the outcome loop's own dialog-driven looping to decide when to dispose — this
 * class branches on the actual returned {@link TaskOutcome} itself: {@code Completed} disposes;
 * every other outcome keeps the environment stopped, and {@code Aborted} additionally records on
 * the last harvested tip before being kept (D19).
 *
 * <p>Revocation is handled inline rather than through {@link
 * com.github.oinsio.gnomish.app.take.RevocationHandler} (FR15 of add-tracker-port): that class's
 * salvage/push ports are host-shaped (against a worktree path), whereas the sandboxed protocol is
 * exactly {@link SandboxRunSupport#revocationSalvageAndPush} — in-box commit plus a
 * cloneDir-rooted push, no worktree involved. A revoked box is left exactly as the claim loss
 * found it (running or not): the next sweep tick classifies it unowned and stops it, per design
 * D3 — no separate disposal here.
 *
 * <p>No sweep-lifecycle pass runs here, unlike {@link ContainerTerminalDrive}'s {@code run} path
 * (FR6, NFR-P1 of add-serve-sandbox-lifecycle). The tracked entry points own their own pass: {@code
 * take} sweeps once at startup with the ownership verdict of its tenure book and tracker ({@link
 * TakeCommandSupport#sweepSandboxLifecycle}), and {@code serve} sweeps on its periodic tick, off
 * the slot path by requirement. A pass here would be a third one — on the slot thread, and blind:
 * a claim-time pass carries no ownership verdict, and a no-verdict pass skips every {@code tracked}
 * object by construction, so the only objects it could ever act on are the {@code manual} ones of
 * somebody else's {@code gnomish run} session — acted on outside the daemon's ledger and vitals.
 *
 * <p>A park here records its outcome on the branch and settles its marker exactly as host mode does
 * (FR10, design D12 of harden-task-branch-contract). Both halves used to be missing: the
 * factory-side bare-object repository implemented only the plain {@code TaskRepository}, so a
 * container park wrote nothing at all and every later resume re-parked the task against a branch
 * that had no park on it. The repository is a {@code TaskLifecycleStore} now, and this class drives
 * its {@code recordPark}/{@code confirmTerminalWrite} pair through the shared protocol.
 *
 * <p>Kept in sync with {@link TakeEngineExecution}: both drive one engine run per claim through
 * the same {@code RunAssembly.assemble} contract, and in particular both hand it the task's
 * <em>law binding</em> — the repository and the commit its {@code .gnomish/} law and
 * external-check pin are read from (design D12 of add-base-ref-resolution) — as a constructor
 * argument taken from the claim, never derived per medium. A binding that changes on one side and
 * not the other would make the same task read different law in host and container mode. Both end
 * on the same terminal path: the slot's {@link TakeOutcomeDispatch}, which carries the
 * terminal-write retry derived from the slot's time equipment and the slot's abort fuse (design D22 of
 * supervise-daemon-loops-and-embed-dashboard); each twin only builds its {@link
 * TerminalTransitions} from its own park and finish closures, so neither can retry or abort a
 * terminal write differently from the other.
 *
 * <p>Kept in sync with {@link com.github.oinsio.gnomish.app.take.RevocationHandler}: both must end
 * a revoked claim with the same two tracker writes — {@code postNote} of the one {@link
 * RevocationStopNote} followed by {@code release}, and never {@code park}, {@code recordAbort} or
 * {@code finish} (FR15 of add-tracker-port) — and both settle the leftovers through the one {@link
 * NoSalvageOverVerification} (design D22 of migrate-verify-to-executor-contract). Only the salvage
 * mechanics differ by medium, which is why this end calls {@link
 * SandboxRunSupport#revocationSalvageAndPush} where the host end acts on a worktree path. An exit
 * that changed on one medium alone would make the two modes report the same event differently.
 *
 * <p>Implements FR1 of add-serve-sandbox-lifecycle; FR9, FR12, FR13, FR15, FR18, D2, D3, D19 of
 * add-tracker-port and add-sandbox-core; FR18, FR22 of supervise-daemon-loops-and-embed-dashboard
 * (the terminal path is the slot's outcome dispatch, design D22).
 *
 * @param assembly builds the {@code EnginePorts} bundle for the run; never null
 * @param branches the branch port the delivered cleanup classifies the tip through; never null
 * @param dispatch the slot's outcome dispatch ({@link SlotWiring#outcomeDispatch()}); never null
 * @param credentialEnvVarsToScrub the declared credential variable names scrubbed from agent
 *     environments; never null
 * @param claimLossFlag the per-run heartbeat claim-loss flag consulted at each round boundary;
 *     never null
 * @param epochs the run's tenure book, under whose epoch for the task the flag is consulted (design
 *     D16 of harden-verification-integrity); never null
 * @param law the run's law, opened once where its binding was first known — which repository and
 *     tree this task's pipeline law and external-check pin are read from (design D12 of
 *     add-base-ref-resolution; D8 as amended 2026-12-04 of harden-verification-integrity); never null
 */
record TakeContainerEngineExecution(
        RunAssembly assembly,
        TaskBranchGit branches,
        TakeOutcomeDispatch dispatch,
        List<String> credentialEnvVarsToScrub,
        ClaimLossFlag claimLossFlag,
        ClaimEpochSource epochs,
        OpenedLaw law) {

    /**
     * Runs the engine exactly once against {@code support} (see class javadoc).
     *
     * @param order the take order the run executes: the pipeline it advances through (the task's
     *     own law on a fresh claim, design D6 of introduce-take-order), and the tracker, task identity and instance identity for the revocation check and the
     *     terminal write; never null
     * @param support the sandboxed-run bundle the run executes against; never null
     * @param branch the task's local branch as the adoption owner answered it — the one the
     *     delivered cleanup behind a confirmed finish writes to; never null
     * @param context the task context to run with; never null
     * @param state the state to run with; never null
     * @param pending the interrupted verification to re-verify, or {@code null} for a normal run
     * @return the {@link TakeResult} the terminal outcome maps to
     */
    TakeResult run(
            TakeOrder order,
            SandboxRunSupport support,
            LocalTaskBranch branch,
            TaskContext context,
            TaskState state,
            @Nullable PendingVerification pending) {
        PipelineDefinition definition = order.run().definition();
        var persistence = new RevocationCheckingAttemptPersistence(
                support.persistence(), order.tracker(), order.ref(), order.instanceId(), claimLossFlag, epochs);
        // D5 of define-executor-contract: the describe preflight in the task's box, live since the
        // first-box step (fresh) or the reattach (resume), before the engine; every failure parks
        // the task as an invalid law does, the box kept stopped as every park keeps it.
        var described = assembly.describe(
                order.run(), DescribeMedium.box(support, state.position()), credentialEnvVarsToScrub, law);
        if (described instanceof LawDescription.Refused(var errors)) {
            support.keepStopped();
            return TaskTierLaw.parkUndescribed(law.binding(), errors, order, state);
        }
        var assembled = assembly.withSandbox(support.pieces(pending, law.environmentLaw()))
                .withDecisionLog(support.taskRepository())
                .assemble(order.run(), context, state, persistence, credentialEnvVarsToScrub, (DescribedLaw) described);

        TaskOutcome outcome = new Engine().run(definition, context, state, support.workspace(), assembled.ports());

        var revocation = persistence.revocation();
        if (revocation.isPresent()) {
            // A salvage the gnome range rule refused is answered here, not thrown: the claim is lost,
            // so the stop posts its note and releases and never parks (D28 rule 4, the exception).
            var leftovers = support.revocationSalvageAndPush(order.taskId());
            String note = RevocationStopNote.of(RevocationDetectedException.reasonFor(revocation.get()), leftovers);
            order.tracker().postNote(order.ref(), note);
            order.tracker().release(order.ref());
            return new TakeResult.Revoked(outcome.finalState(), UntrustedText.factory(note));
        }

        settleTerminalBoundary(support, outcome);

        String branchName = TaskIdSanitizer.branchName(order.taskId());
        // The park's intent is recorded here, not in settleTerminalBoundary: that method only settles
        // the box (kept stopped), and the outcome commit belongs to the protocol that follows it
        // (FR10, D12 of harden-task-branch-contract). No delivery fence exists in container mode —
        // the recording push is the repository decorator's, best-effort as every container-mode push
        // is — so the verdict handed to the report is Delivered. The completion's intent, by
        // contrast, was recorded inside completeAndDispose, which D19 orders before this point; what
        // remains of it is the cleanup commit, the destructive last step behind the confirmed finish.
        var park = new ParkTransition.Fresh(
                () -> {
                    support.recordPark(outcome, TrackerWrite.OWED);
                    return new ParkDeliveryVerdict.Delivered();
                },
                support::confirmTerminalWrite);
        var cleanup = DeliveredCleanup.container(branches, support);
        var finish = new FinishTransition.Fresh(
                () -> {}, () -> cleanup.cleanUp(order.run().cloneDir(), branch));
        return dispatch.dispatch(outcome, context, branchName, order, new TerminalTransitions(park, finish));
    }

    /**
     * D19: {@code Completed} disposes; every other outcome keeps the box stopped for salvage/resume.
     * Both arms carry the terminal-boundary remote reconciliation (FR3 of fix-lifecycle-push) inside
     * the support bundle's own dispose/keep methods, so a park's branch tip gets its last delivery
     * attempt here without this switch naming git at all.
     */
    private static void settleTerminalBoundary(SandboxRunSupport support, TaskOutcome outcome) {
        switch (outcome) {
            case TaskOutcome.Completed completed -> support.completeAndDispose(completed.finalState());
            case TaskOutcome.Aborted aborted -> {
                support.recordAborted(aborted);
                support.keepStopped();
            }
            case TaskOutcome.Escalated ignored -> support.keepStopped();
            case TaskOutcome.Paused ignored -> support.keepStopped();
        }
    }
}
