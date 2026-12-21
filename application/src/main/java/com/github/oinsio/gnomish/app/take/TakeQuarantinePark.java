package com.github.oinsio.gnomish.app.take;

import com.github.oinsio.gnomish.app.TakeOrder;
import com.github.oinsio.gnomish.app.branch.BranchQuarantineException;
import com.github.oinsio.gnomish.app.branch.BranchQuarantineReport;
import com.github.oinsio.gnomish.app.port.git.BoundaryViolationException;
import com.github.oinsio.gnomish.app.port.tracker.ParkReason;
import com.github.oinsio.gnomish.app.port.tracker.TaskRef;
import com.github.oinsio.gnomish.app.port.tracker.Tracker;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The quarantine arm of a claimed take run (FR15 of harden-task-branch-contract): a branch that
 * classifies to one of the three shapes no automatic recovery can converge parks the task for a
 * human on that FIRST classification, with the diagnosis in the report — and spends no attempt of
 * the unified recovery accounting doing it.
 *
 * <p>This is deliberately NOT the crash arm ({@link TakeCrashAbort}). Routing a quarantine through
 * {@code recordAbort} would count an attempt against a branch whose next read is guaranteed to be
 * identical, so the task would return to {@code Ready}, be claimed again, classify the same way,
 * and burn the fuse one pickup at a time — the crash loop UX2 names, arriving at the same park K
 * pickups late and with the diagnosis buried under K identical aborts. Stopping here reaches the
 * same terminal state immediately, and the attempts already on record are quoted in the report
 * rather than added to.
 *
 * <p>The park is best-effort in the same shape as {@link AbortHandler}'s tracker writes (NFR-R2): a
 * tracker that cannot be written to must not turn the quarantine into an escaping exception — the
 * run has decided to stop for a human either way, and the report travels back in the result.
 *
 * <p>A boundary violation raised outside a round takes the same park for the same reason, with the
 * violation's sentence where a shape's diagnosis stands (design D28 rule 4 of
 * harden-verification-integrity).
 *
 * <p>A delivered task whose record behind the tip cannot be read takes the same park, with the
 * report's delivered form (design D3 as amended 2026-12-20 of model-task-run-aggregate).
 *
 * <p>Implements FR15, NFR-O2, UX2 of harden-task-branch-contract; FR23 of
 * harden-verification-integrity; FR16 of fix-untruthful-operator-reports; UX2 of
 * model-task-run-aggregate.
 */
public final class TakeQuarantinePark {

    private static final Logger log = LoggerFactory.getLogger(TakeQuarantinePark.class);

    private final RecordedStateRead states;

    /**
     * @param states the read of the state the task branch records, which the result carries
     *     (design D14 of fix-untruthful-operator-reports); never null
     */
    public TakeQuarantinePark(RecordedStateRead states) {
        this.states = states;
    }

    /**
     * Parks the order's task as {@code AwaitingHuman(INFRA)} with the quarantine report.
     *
     * @param order the take order whose branch cannot be recovered: its factory clone and task,
     *     whose recorded state the result carries, the claimed task, whose already-fetched
     *     accounting is quoted in the report so no extra tracker read is paid for, and the tracker
     *     for the best-effort park; never null
     * @param quarantine the classification that stopped the run; never null
     * @return the terminal {@link TakeResult.AwaitingHuman} carrying the report
     */
    public TakeResult onQuarantine(TakeOrder order, BranchQuarantineException quarantine) {
        String taskId = order.taskId();
        var facts = order.trackerTask().abortFacts();
        // A delivered task's report says that only the finish is owed (UX2 of model-task-run-aggregate).
        String report = quarantine.delivered()
                ? BranchQuarantineReport.ofDelivered(taskId, quarantine.shape(), facts)
                : BranchQuarantineReport.of(taskId, quarantine.shape(), facts);
        return park(order, report, quarantine);
    }

    /**
     * Parks the order's task as {@code AwaitingHuman(INFRA)} for a boundary violation raised outside
     * a round — by the resume's lifecycle commit or its salvage — with the violation's own sentence
     * as the diagnosis and no abort counted (design D28 rule 4 of harden-verification-integrity):
     * the next pickup would read the same range or the same kept box and be refused the same way.
     *
     * @param order the take order whose resume was refused, as for {@link #onQuarantine}; never null
     * @param violation the refusal that stopped the run; never null
     * @return the terminal {@link TakeResult.AwaitingHuman} carrying the report
     */
    public TakeResult onViolation(TakeOrder order, BoundaryViolationException violation) {
        return park(
                order,
                BranchQuarantineReport.ofViolation(
                        order.taskId(), violation.reason(), order.trackerTask().abortFacts()),
                violation);
    }

    /**
     * The park of both arms: the state the task's registered commit records is read in the factory
     * clone before the park runs, and the result carries it, or none when no state can be read —
     * never a state made up for the occasion (design D14 of fix-untruthful-operator-reports).
     */
    private TakeResult park(TakeOrder order, String report, RuntimeException cause) {
        TaskRef ref = order.ref();
        log.error(OperatorEvent.TASK_QUARANTINED.head() + "Quarantining task {}", ref.id(), cause);
        @Nullable TaskState finalState = states.read(order.run().cloneDir(), order.taskId());
        parkBestEffort(order.tracker(), ref, report);
        return new TakeResult.AwaitingHuman(finalState, ParkReason.INFRA, report);
    }

    private static void parkBestEffort(Tracker tracker, TaskRef ref, String report) {
        try {
            tracker.park(ref, ParkReason.INFRA, report);
        } catch (RuntimeException unparked) {
            log.error(
                    OperatorEvent.QUARANTINE_PARK_FAILED.head()
                            + "park(INFRA) failed for quarantined task {}; stopping for a human anyway",
                    ref.id(),
                    unparked);
        }
    }
}
