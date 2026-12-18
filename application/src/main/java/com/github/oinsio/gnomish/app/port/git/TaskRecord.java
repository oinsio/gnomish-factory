package com.github.oinsio.gnomish.app.port.git;

import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import com.github.oinsio.gnomish.domain.engine.TaskRun;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The task-lifecycle pieces a task repository stores and reads back for one task — its {@link
 * TaskContext}, the commit its branch was created from, when it was created, its terminal outcome
 * (if any), its last escalation, and the durable "tracker-write pending" marker. Kept as a bundle
 * rather than a domain aggregate because no single domain aggregate bundles context, origin and
 * lifecycle outcome yet (design D1 of add-git-workflow: {@code TaskRepository} is a seam separate
 * from the engine).
 *
 * <p>A port-level value type: every component is either a domain type or a plain scalar, so the
 * resume path reads a task's recorded lifecycle without touching the git adapter's {@code
 * task.json} wire format (FR12b, design D12 of split-into-modules). It was previously the git
 * adapter's own {@code TaskJsonContent}, whose {@code outcome} was the {@code task.json} DTO
 * itself; the adapter now maps that DTO onto {@link RecordedOutcome} as it reads.
 *
 * <p>A rewrite carries a record over whole ({@code TaskJsonMapper.toDto} takes it with only the
 * three components a write decides), so the interrupted-round denials survive every rewrite by
 * type: dropping them means building a record that lacks them (design D16 of
 * fix-egress-denial-channel).
 *
 * <p>Implements FR3, FR4 of add-git-workflow; FR12b of split-into-modules; FR16 of
 * fix-egress-denial-channel; FR14 of model-task-run-aggregate.
 *
 * @param context the task's identity, description and decisions; never null
 * @param baseCommit the commit the task branch was created from; never null
 * @param createdAt when the task was created; never null
 * @param outcome the recorded terminal outcome, or {@code null} while a visit is in progress
 * @param lastEscalation the last escalation report, or {@code null} if the task was never escalated
 * @param trackerWritePending {@code true} when a recorded terminal park's tracker write is still
 *     outstanding — the durable "tracker-write pending" marker reconcile-on-resume reads (FR10 of
 *     add-claim-heartbeat)
 * @param pin the durable base pin — the ref name, its namespace and the tier that produced it, or
 *     {@link BasePin#UNPINNED} for a legacy {@code baseCommit}-only document (FR7 of
 *     add-base-ref-resolution)
 * @param interruptedRoundDenials the denials of rounds no record reports, each once by its identity,
 *     appended by the denials commit (FR16 of fix-egress-denial-channel); empty for a task that has
 *     none; they influence no other component
 */
public record TaskRecord(
        TaskContext context,
        String baseCommit,
        Instant createdAt,
        @Nullable RecordedOutcome outcome,
        @Nullable EscalationReport lastEscalation,
        boolean trackerWritePending,
        BasePin pin,
        List<Denial> interruptedRoundDenials) {

    public TaskRecord {
        interruptedRoundDenials = List.copyOf(interruptedRoundDenials);
    }

    /**
     * The task run this record and {@code state} hold together, built by the run's own constructor
     * and no rule (design D17 of model-task-run-aggregate): the facts of the task's birth and the
     * interrupted-round denials stay here, in the adapter's document.
     *
     * @param state the progress the same commit's {@code state.json} records; never null
     * @return the task run; never null
     */
    public TaskRun run(TaskState state) {
        return new TaskRun(context, state, outcome, lastEscalation, trackerWritePending);
    }
}
