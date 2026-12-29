package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.git.RecordedRoundsRead;
import com.github.oinsio.gnomish.app.port.git.TaskGit;
import com.github.oinsio.gnomish.app.port.tracker.HumanReply;
import com.github.oinsio.gnomish.app.port.tracker.ParkReason;
import com.github.oinsio.gnomish.app.take.ParkLanding;
import com.github.oinsio.gnomish.app.take.ParkTransition;
import com.github.oinsio.gnomish.app.take.TakeOutcomeMapper;
import com.github.oinsio.gnomish.app.take.TakeResult;
import com.github.oinsio.gnomish.app.take.TerminalWriteRetry;
import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.domain.engine.Position;
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome;
import com.github.oinsio.gnomish.domain.engine.RecordedRuleCheck;
import com.github.oinsio.gnomish.domain.engine.RunState;
import com.github.oinsio.gnomish.domain.engine.TaskOutcome;
import com.github.oinsio.gnomish.domain.engine.TaskRun;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import java.nio.file.Path;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The routes a resumable branch takes once it is loaded — the second half of {@link
 * TakeDispositionResume}'s table, split out to keep both files inside the project's file-size
 * guidance. The first half decides on the branch's {@linkplain
 * com.github.oinsio.gnomish.domain.branch.BranchShape shape}; this one loads the run and switches
 * over its {@link RunState}, with no default arm (design D19 of model-task-run-aggregate). Inside
 * the arms it reads what a run state deliberately does not carry: whether a park's pending-write
 * marker is still set, and which kind of park it is.
 *
 * <p>{@code Aborted} is deliberately NOT refused here (contrast manual-run {@link
 * GitResumeRunner}, which refuses it): the abort protocol (FR14) intentionally returns a below-K
 * abort to {@code Ready} so a later claim retries it from the last durably recorded {@code
 * state.json} position. Refusing would strand every below-K abort as permanently un-takeable and
 * break the K-fuse retry loop.
 *
 * <p>Implements FR9, D3 of add-tracker-port; FR10, D10, NFR-C1 of add-claim-heartbeat; FR1 of
 * add-serve-sandbox-lifecycle; FR2, FR9, FR12 of harden-task-branch-contract; FR4, FR7, FR11 of
 * make-checkpoint-gate-durable; FR2 of fix-terminal-receipt-convergence; FR8, NFR-R1 of add-decision-arbiter;
 * FR15, FR16 of model-task-run-aggregate; FR11, FR15 of add-signal-transitions.
 *
 * @param <B> the loaded-branch bundle {@code mechanics} produces
 * @param retry the bounded terminal-write retry every reconciled tracker write runs under — the
 *     slot wiring's, built on the composition root's time source (FR18 of
 *     supervise-daemon-loops-and-embed-dashboard)
 */
record TakeLoadedBranchRoutes<B extends ResumedBranch>(
        ResumeMechanics<B> mechanics, TakeDecisionResume<B> decisionResume, TaskGit git, TerminalWriteRetry retry) {

    private static final Logger log = LoggerFactory.getLogger(TakeLoadedBranchRoutes.class);

    /**
     * The loaded-branch routes: every run state resumes from what the branch itself records, and
     * what an arm turns on beyond the state, a still-set pending-write marker or the kind of park,
     * is read from the loaded run.
     */
    TakeResult route(TakeOrder order) {
        // The one place the order is unpacked for the branch load: the bootstraps behind
        // loadBranch are shared with manual run --resume, which has no take order (FR5, design
        // Sync surfaces of introduce-take-order).
        Path cloneDir = order.run().cloneDir();
        String taskId = order.taskId();
        B branch = mechanics.loadBranch(cloneDir, taskId);
        if (branch == null) {
            // Reconcile-on-resume's Completed case (FR10, D10, NFR-C1 of add-claim-heartbeat): the
            // delivered outcome is durable and only the tracker write is missing. Recover the state
            // from history and post the deferred finish with zero engine rounds, through
            // TakeFinishReport + the ClaimGuard pre-write check, so a racing takeover is never
            // clobbered. No environment in either mode: a history read and a tracker write.
            return new TakeReconcileFinish(git).deliverCompleted(order, retry);
        }
        TaskState finalState = branch.recorded().stateOrStart(order.run().definition());
        // The run state is asked of the state as recorded, the one the classifier asked (design D19
        // of model-task-run-aggregate). Every state has its own arm and there is no default, so a
        // run state added later fails the build here until it is routed.
        return switch (branch.run(finalState).runState()) {
            case RunState.CompletedUncleaned() -> finishUncleaned(order, branch, finalState);
            case RunState.AwaitingApproval() -> {
                TakeResult owed = deliverOwedPark(order, branch, finalState);
                yield owed != null ? owed : resumeAtGate(order, branch, finalState, gateOf(finalState));
            }
            case RunState.Parked() -> {
                TakeResult owed = deliverOwedPark(order, branch, finalState);
                yield owed != null ? owed : resumeParked(order, branch, finalState);
            }
            // FR7 of make-checkpoint-gate-durable: the abort is continued without a reply, so it is
            // consumed by the resumed write before the engine runs, never left on the tip under a
            // live run. An abort owes no park, so no owed park is looked for.
            case RunState.Aborted() -> decisionResume.resumeReturned(order, branch, finalState);
            case RunState.Created(), RunState.InProgress(), RunState.Answered() -> {
                // FR12 of harden-task-branch-contract, D12 step 5 of add-decision-arbiter: a decision
                // durable on the branch still owes the tracker its acknowledge or its advisory note,
                // re-driven before any round. Only a run with no outcome pays the reads that detect it.
                AnsweredTipRedrive.settle(order, git.store(), branch, finalState);
                yield mechanics.resumeWithoutDecision(order, branch, finalState);
            }
        };
    }

    /**
     * Reconcile-on-resume, the park case: a park whose durable "tracker-write pending" marker is
     * still set recorded a park whose receipt never landed. The marker alone cannot say whether the
     * tracker write did: a kill between the write and its receipt leaves the same branch as a write
     * that never happened. The tracker's tenure history can (FR2 of
     * fix-terminal-receipt-convergence): a PARK boundary means the park landed and a human has since
     * returned the task, so the receipt is recorded and the caller goes on to the ordinary resume,
     * consuming the human's reply or approval (design D6: roll forward, no re-drive). Otherwise the
     * deferred park is completed and the run exits, with zero engine rounds and no paid gnome run.
     *
     * @return the result of the re-driven park, or {@code null} when no park is owed or it landed
     */
    private @Nullable TakeResult deliverOwedPark(TakeOrder order, B branch, TaskState finalState) {
        if (!isOrphanedPark(branch)) {
            return null;
        }
        Path cloneDir = order.run().cloneDir();
        Runnable clearMarker = () -> mechanics.confirmTerminalWrite(cloneDir, branch);
        if (ParkLanding.confirmFromHistory(order, clearMarker, log)) {
            return null;
        }
        // The same fence a fresh park runs (FR4, FR5 of fix-lifecycle-push): the resume-start
        // catch-up is best-effort, so an unreachable origin still shows in the re-posted park.
        return new TakeReconcile(git)
                .deliverPark(
                        branch,
                        finalState,
                        clearMarker,
                        order,
                        git.branches().fenceParkDelivery(cloneDir, order.taskId()),
                        retry);
    }

    /**
     * The CompletedUncleaned run (FR9, FR10 of harden-task-branch-contract): the tip records
     * Completed while its envelope is still there, frozen by a kill between the outcome commit and
     * the tracker finish. Finish it: probe the tracker, re-drive the write only if it is genuinely
     * absent, then commit the cleanup. It never re-enters the engine, since every stage passed
     * already and re-running the last one would pay for delivered work (NFR-C1).
     */
    private TakeResult finishUncleaned(TakeOrder order, B branch, TaskState finalState) {
        DeliveredCleanup cleanup = mechanics.deliveredCleanup(branch);
        return new TakeReconcileFinish(git)
                .finishUncleaned(
                        branch,
                        finalState,
                        () -> cleanup.cleanUp(order.run().cloneDir(), branch.branch()),
                        order,
                        retry);
    }

    /**
     * A parked run. Only a genuine ESCALATION-kind park goes through the decision dialog (design
     * D3). The outcome guard matters because the last escalation is carried forward across later
     * rounds (the task run carries it through every event, {@code TaskRun#handle}), so a pause can
     * still carry a stale escalation report; such a park continues on the return alone (FR9, D12),
     * consumed by the resumed write before the engine runs (FR7 of make-checkpoint-gate-durable).
     */
    private TakeResult resumeParked(TakeOrder order, B branch, TaskState finalState) {
        if (isEscalationDecision(branch.outcome(), branch.lastEscalation())) {
            return decisionResume.resume(order, branch, finalState);
        }
        return decisionResume.resumeReturned(order, branch, finalState);
    }

    /**
     * The gate a run in {@link RunState.AwaitingApproval} stands at. The cast cannot fail: the run
     * answers that state exactly when its recorded position is a gate.
     */
    private static String gateOf(TaskState finalState) {
        return ((Position.AwaitingApproval) finalState.position()).stage();
    }

    /**
     * A tip at a gate (FR4, FR11, design D2, D8 of make-checkpoint-gate-durable). When the gate's
     * own park is recorded, a checkpoint or a pipeline mismatch ({@link TaskRun#parkedAtGate}), and,
     * since an orphaned park was settled above, its marker cleared, a human has read that park and
     * returned the task. A reply they left is handed over with the approval ({@link
     * TakeCheckpointReturn}), and the task run alone decides what it does (design D25 of
     * add-signal-transitions). With no recorded park of the gate, a reply stays unread in the tracker
     * until the human returns the park this run is about to deliver.
     *
     * <p>With no reply, a gate whose pending signal lost its rule, or whose stage left the pipeline, owes
     * no checkpoint, since no approval could open it (FR15 of add-signal-transitions): the engine is
     * handed the gate as it stands and ends the run as a pipeline mismatch, which the ordinary park exit
     * records. A returned checkpoint is otherwise approved. What is left is a park that was lost before
     * it was recorded (a kill between the round commit and the park commit, or a stale earlier outcome on
     * the tip), and a returned mismatch whose rule is back: the checkpoint the gate is owed is recorded
     * and delivered, and the run exits without running a stage.
     */
    private TakeResult resumeAtGate(TakeOrder order, B branch, TaskState finalState, String gate) {
        var gateReturn = new TakeCheckpointReturn<>(mechanics);
        List<HumanReply> replies =
                branch.run(finalState).parkedAtGate() ? order.tracker().collectDecisions(order.ref()) : List.of();
        if (!replies.isEmpty()) {
            return gateReturn.resumeWithReply(
                    order, branch, finalState, gate, replies.getLast().body());
        }
        if (RecordedRuleCheck.missing(order.run().definition(), finalState).isPresent()) {
            return mechanics.resumeWithoutDecision(order, branch, finalState);
        }
        if (branch.outcome() instanceof RecordedOutcome.Paused(String passed) && passed.equals(gate)) {
            return gateReturn.resumeWithoutReply(order, branch);
        }
        var paused = new TaskOutcome.Paused(finalState, branch.context(), gate);
        // A fresh park (its intent is not on the branch yet), receipt included.
        var park = new ParkTransition.Fresh(
                () -> mechanics.recordPark(order, branch, paused),
                () -> mechanics.confirmTerminalWrite(order.run().cloneDir(), branch));
        return new TakePauseExit(new RecordedRoundsRead(git.store()))
                .finish(paused, branch.branchName(), order, retry, park);
    }

    /**
     * A just-claimed branch carries a park whose receipt is owed when its durable "tracker-write
     * pending" marker is still set AND its recorded outcome is a park ({@code Escalated}/{@code
     * Paused}) (FR10, D10, NFR-C1); whether the tracker write itself landed is the tracker's
     * history to say. Package-private so the guard is unit-tested over the pending/outcome matrix.
     */
    static boolean isOrphanedPark(ResumedBranch branch) {
        return branch.trackerWritePending()
                && (branch.outcome() instanceof RecordedOutcome.Escalated
                        || branch.outcome() instanceof RecordedOutcome.Paused);
    }

    /**
     * A recorded outcome is routed through the decision dialog only when it is a genuine
     * ESCALATION-kind park: an {@code Escalated} outcome whose last escalation has the park reason
     * {@link ParkReason#ESCALATION}, which {@link TakeOutcomeMapper#parkReason} alone gives (design
     * D3 of add-tracker-port; D8, D12 of model-task-run-aggregate).
     *
     * <p>Package-private so the predicate is unit-testable over the full outcome/report matrix.
     */
    static boolean isEscalationDecision(@Nullable RecordedOutcome outcome, @Nullable EscalationReport lastEscalation) {
        return outcome instanceof RecordedOutcome.Escalated
                && lastEscalation != null
                && TakeOutcomeMapper.parkReason(lastEscalation) == ParkReason.ESCALATION;
    }
}
