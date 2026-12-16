package com.github.oinsio.gnomish.status;

import com.github.oinsio.gnomish.domain.engine.EngineEvent;
import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.domain.engine.TaskOutcome;
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot;
import com.github.oinsio.gnomish.domain.engine.port.EngineEventListener;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/**
 * The per-task holder of a pickup's engine facts (design D3 of fix-untruthful-operator-reports):
 * an {@link EngineEventListener} that keeps, per task id, the task's totals of the <em>first</em>
 * {@code RunStarted} after the pickup's start (the pickup's {@link PickupBaseline}, D2) and the
 * escalation report of the last {@code TaskFinished} (D7). The summary of {@code take} and {@code
 * serve} is assembled from a result that carries the final state only, so the baseline travels
 * beside it here; {@code HeartbeatProgress} is the in-repo model.
 *
 * <p><b>Lifecycle.</b> The entry point that starts a pickup calls {@link #pickupStarted} before any
 * engine run can start, which drops whatever an earlier pickup of the same task id left (the first
 * risk of the design). The readers do not consume: the log line and the ledger line of one result
 * are assembled separately and read the same facts. A task with no entry had no engine run in this
 * pickup, and reads as such: its baseline is the task's totals at the result (D2) and it has no
 * escalation report.
 *
 * <p><b>Thread-safety.</b> The engine thread writes through {@link #onEvent}; the entry point and
 * the assemblers call {@link #pickupStarted} and the reads from their own threads. The store is a
 * {@link ConcurrentHashMap} of immutable entries, each update one atomic {@code compute} whose
 * function only builds a value: no lock is held across a call out of this class, and no thread is
 * added (D12). {@link #onEvent} returns promptly and cannot throw, per the listener's contract.
 *
 * <p>Implements FR5, FR8 of fix-untruthful-operator-reports.
 */
public final class PickupHolder implements EngineEventListener {

    private final Map<String, Entry> byTask = new ConcurrentHashMap<>();

    /**
     * Records the facts the event carries: the totals of {@code RunStarted} when the task's pickup
     * has no baseline yet (a later run start keeps the first), and the escalation report of {@code
     * TaskFinished}, or none when the run ended otherwise. Every other event is ignored.
     *
     * <p>Implements FR5, FR8 of fix-untruthful-operator-reports.
     *
     * @param event the event that just occurred; never null
     */
    @Override
    public void onEvent(EngineEvent event) {
        if (event instanceof EngineEvent.RunStarted started) {
            PickupBaseline baseline = new PickupBaseline(started.totals());
            byTask.compute(started.taskId(), (id, held) -> withRunStart(held, baseline));
        } else if (event instanceof EngineEvent.TaskFinished finished) {
            @Nullable EscalationReport report = reportOf(finished.outcome());
            byTask.compute(finished.taskId(), (id, held) -> new Entry(held == null ? null : held.baseline(), report));
        }
    }

    /**
     * Starts a pickup of {@code taskId}: drops the facts an earlier pickup of the same task left,
     * so the next {@code RunStarted} is this pickup's first. Called by the entry point that takes
     * the task, before its engine can run.
     *
     * <p>Implements FR5 of fix-untruthful-operator-reports.
     *
     * @param taskId the engine task id, equal to the taken {@code TaskRef}'s id; never null
     */
    public void pickupStarted(String taskId) {
        byTask.remove(taskId);
    }

    /**
     * The baseline of the pickup of {@code taskId}: the totals its first engine run started from,
     * or {@link PickupBaseline#noEngineRun} of {@code taskTotals} when no engine ran in it. Does
     * not consume the entry.
     *
     * <p>Implements FR5 of fix-untruthful-operator-reports.
     *
     * @param taskId the engine task id; never null
     * @param taskTotals the task's totals at the pickup's terminal result; never null
     * @return the pickup's baseline; never null
     */
    public PickupBaseline baseline(String taskId, UsageSnapshot taskTotals) {
        Entry held = byTask.get(taskId);
        PickupBaseline baseline = held == null ? null : held.baseline();
        return baseline == null ? PickupBaseline.noEngineRun(taskTotals) : baseline;
    }

    /**
     * The escalation report the pickup of {@code taskId} ended with, empty when its last engine
     * run ended otherwise or no engine ran. Does not consume the entry.
     *
     * <p>Implements FR8 of fix-untruthful-operator-reports.
     *
     * @param taskId the engine task id; never null
     * @return the escalation report, or empty; never null
     */
    public Optional<EscalationReport> escalation(String taskId) {
        Entry held = byTask.get(taskId);
        return held == null ? Optional.empty() : Optional.ofNullable(held.escalation());
    }

    private static @Nullable EscalationReport reportOf(TaskOutcome outcome) {
        return outcome instanceof TaskOutcome.Escalated escalated ? escalated.report() : null;
    }

    /**
     * The entry after a run start: the first run start of the pickup sets the baseline, a later
     * one keeps it. A static method, not one of {@link Entry}'s: some mutations of a record's own
     * methods cannot be redefined by PIT (hcoles/pitest#1285), so the record stays inert.
     */
    private static Entry withRunStart(@Nullable Entry held, PickupBaseline baseline) {
        if (held == null) {
            return new Entry(baseline, null);
        }
        return held.baseline() == null ? new Entry(baseline, held.escalation()) : held;
    }

    /** The facts of one pickup so far; immutable, so a reader always sees a coherent pair. */
    private record Entry(
            @Nullable PickupBaseline baseline, @Nullable EscalationReport escalation) {}
}
