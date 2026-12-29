package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.git.ParkDeliveryVerdict;
import com.github.oinsio.gnomish.app.port.tracker.ParkReason;
import com.github.oinsio.gnomish.app.port.tracker.TaskRef;
import com.github.oinsio.gnomish.app.port.tracker.Tracker;
import com.github.oinsio.gnomish.app.take.GuardedPark;
import com.github.oinsio.gnomish.app.take.ParkTransition;
import com.github.oinsio.gnomish.app.take.TakeOutcomeMapper;
import com.github.oinsio.gnomish.app.take.TakeResult;
import com.github.oinsio.gnomish.app.take.TerminalWriteRetry;
import com.github.oinsio.gnomish.domain.engine.TaskOutcome;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Closes the gap {@link TakeOutcomeMapper} deliberately leaves open for a fresh {@code
 * Escalated} outcome (task 5.8, design D12): {@link TakeOutcomeMapper#map} decides the
 * {@link ParkReason} and renders report text, never calling the tracker — this
 * class builds the real, operator-facing report and performs the actual {@link
 * Tracker#park(TaskRef, ParkReason, String)} call, so a take run ends identically with or
 * without a TTY: park with the report, then exit (FR13, UX3). There is no in-run decision
 * wait — the return path is stated in the report text itself, not a console prompt.
 *
 * <p>The reason split is reused verbatim from {@link TakeOutcomeMapper#parkReason}, not
 * reimplemented: {@code AttemptsExhausted}, {@code DecisionNeeded} and {@code BudgetExhausted}
 * stop the task itself ({@link ParkReason#ESCALATION}, the glossary's park reason); {@code
 * CannotVerify}/{@code CannotExecute}/{@code PipelineMismatch} need an environment or pipeline fix
 * followed by a bare retry ({@link ParkReason#INFRA}), and no reply is expected or consumed on
 * that path (design D3's one-bypass-attempt protocol). The park reason does not say whether a reply
 * is required: only a question requires one. So an {@code ESCALATION} park ends with one of two
 * sentences (UX3 of model-task-run-aggregate): a question asks the operator to reply and move the
 * task back to ready, any other kind asks them to move it back and says a reply is optional. An
 * {@code INFRA} park asks them to fix the issue and move the task back to ready. The comment, which
 * holds the question, the task's decisions and the return path, is composed by {@link
 * EscalationParkComment}, the one function the re-park of {@link TakeDecisionResume} calls too (D9
 * of add-decision-arbiter), and it reads {@code TaskRun.replyRequired} for the choice (D16 of
 * model-task-run-aggregate).
 *
 * <p>Scope note: only the {@code Escalated} case is closed here. {@code Completed} → {@code
 * finish} is closed by {@link TakeFinishReport} (task 5.11); {@code Paused} → {@code
 * park(CHECKPOINT)} is closed by {@link TakePauseExit}.
 *
 * <p>Implements FR13, D12, UX3 of add-tracker-port; FR12 of model-task-run-aggregate; FR7 of
 * add-signal-transitions.
 */
final class TakeEscalationExit {

    private static final Logger log = LoggerFactory.getLogger(TakeEscalationExit.class);

    private TakeEscalationExit() {}

    /**
     * Parks {@code escalated} on the tracker with a report combining the rendered escalation
     * description and a reason-appropriate return-path sentence, then returns the matching
     * {@link TakeResult.AwaitingHuman} (FR13, D12, UX3).
     *
     * <p>The {@code tracker.park} write is git-unfenced, so it is guarded by {@link
     * GuardedPark#attempt}, which precedes it with the claim-still-ours check (FR7, design D6 of
     * add-claim-heartbeat): when the claim was reaped or taken over mid-run, the park is skipped
     * with a WARN rather than overwriting the new holder's tracker state — the run still returns
     * the {@link TakeResult.AwaitingHuman} built here (the branch carries the outcome; the residual
     * TOCTOU costs at most a stray label).
     *
     * <p>Implements FR13, D12, UX3 of add-tracker-port; FR7 of add-claim-heartbeat.
     *
     * @param escalated the fresh engine escalation to exit the run with; never null
     * @param order the take order whose task is parked: its tracker, the task's identity, and this
     *     instance's identity for the pre-write claim check; never null
     * @param retry the bounded terminal-write retry the park runs under — the caller's, built on
     *     the composition root's time source (FR18 of supervise-daemon-loops-and-embed-dashboard);
     *     never null
     * @return the {@link TakeResult.AwaitingHuman} the park call was made with; never null
     */
    static TakeResult exit(TaskOutcome.Escalated escalated, TakeOrder order, TerminalWriteRetry retry) {
        return exit(
                escalated,
                order,
                retry,
                // The caller of this convenience overload has already recorded the outcome commit, so
                // the intent here is only the delivery verdict it fenced with — a fresh write either
                // way, which is what keeps it from spending a probe read (FR10).
                new ParkTransition.Fresh(ParkDeliveryVerdict.Delivered::new, () -> {}));
    }

    /**
     * As {@link #exit(TaskOutcome.Escalated, TakeOrder, TerminalWriteRetry)}, but wraps the
     * git-unfenced {@code tracker.park} write in {@code retry} via {@link GuardedPark#attempt} — a
     * tracker outage at the park line is retried with backoff for the bounded hold-the-slot period
     * (FR10, D10, NFR-R3 of add-claim-heartbeat) — running {@code transition}'s receipt once (and
     * only once) the park has landed, clearing the branch's durable "tracker-write pending" marker
     * so a later resume reads the park as settled. On give-up the marker is left set and an ERROR
     * names the unreconciled park; the run still returns {@link TakeResult.AwaitingHuman} (the
     * branch carries the park), and reconcile-on-resume completes the deferred park later. When the
     * pre-write claim-still-ours check shows the claim moved, neither the park nor its receipt runs
     * (the marker stays for the successor's reconcile, never clobbering its state).
     *
     * <p>Implements FR13, D12, UX3 of add-tracker-port; FR7, FR10, D10, NFR-R3 of add-claim-heartbeat.
     *
     * <p>The report gains one extra line when the pre-park delivery fence could not bring origin up
     * to the recorded park (FR5, UX2 of fix-lifecycle-push): the park still lands, and the human
     * reading it learns that the remote does not yet carry the branch they are being asked to look at.
     *
     * @param retry the bounded terminal-write retry the park is made through; never null
     * @param transition the park's branch-side steps (FR10 of harden-task-branch-contract): a fresh
     *     park records its outcome commit and fences its delivery here; a recovered one carries the
     *     verdict its caller's fence already produced and probes the tracker before re-driving the
     *     write. Either way the receipt clears the branch's pending marker once the park lands
     */
    static TakeResult exit(
            TaskOutcome.Escalated escalated, TakeOrder order, TerminalWriteRetry retry, ParkTransition transition) {
        var escalation = escalated.report();
        ParkReason reason = TakeOutcomeMapper.parkReason(escalation);
        // The decisions are the outcome's: the context the run ended with, a decision made in this
        // run included (D15 of add-decision-arbiter); a recovered park hands in the branch's.
        // The delivery note is a part of the fit, known once the park's fence has run (D16 as amended
        // 2026-12-07 of add-decision-arbiter).
        var decisions = escalated.finalContext().decisions();
        // The law the run used, whose rules name the signals a reply may give (D11 of add-signal-transitions).
        var definition = order.run().definition();
        String report = GuardedPark.attempt(
                order,
                reason,
                note -> EscalationParkComment.compose(
                        escalation, escalated.finalState().position(), definition, decisions, note),
                retry,
                transition,
                log,
                "park");
        return new TakeResult.AwaitingHuman(escalated.finalState(), reason, report);
    }
}
