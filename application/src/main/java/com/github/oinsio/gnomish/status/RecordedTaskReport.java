package com.github.oinsio.gnomish.status;

import com.github.oinsio.gnomish.app.port.git.TaskRecord;
import com.github.oinsio.gnomish.domain.engine.AttemptKey;
import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import org.jspecify.annotations.Nullable;

/**
 * The status report of a task as its branch records it: the two documents one registered commit
 * holds, and a reading of the task's law, handed to {@link StatusReport#build}. The record's outcome
 * and last escalation reach the report from here, while a report of a running command has neither.
 *
 * <p>The outcome is null while a visit is in progress, so an interrupted task is shown as in
 * progress, and the recorded terminal outcome otherwise (the {@code cli/task-inspection} capability,
 * "Interrupted task reported honestly").
 *
 * <p>Implements FR13, NFR-O1 of add-git-workflow; FR6 of make-run-headless; FR16 of
 * add-signal-transitions.
 */
public final class RecordedTaskReport {

    private RecordedTaskReport() {}

    /**
     * Builds the report. Pure: it reads nothing.
     *
     * @param record what the commit's {@code task.json} records; never null
     * @param state what the same commit's {@code state.json} records; never null
     * @param law the reading of the task's law; never null
     * @return the report; never null
     */
    public static StatusReport of(TaskRecord record, TaskState state, StatusLawReading law) {
        return StatusReport.build(
                record.context(),
                state,
                law,
                record.lastEscalation(),
                outcomeOf(record),
                record.interruptedRoundDenials());
    }

    /**
     * The recorded outcome in the report's own type. An aborted outcome records the failed attempt as
     * an opaque label only, so the label is shown as the attempt's stage, and the attempt number is a
     * fixed marker.
     */
    private static @Nullable Outcome outcomeOf(TaskRecord record) {
        RecordedOutcome outcome = record.outcome();
        if (outcome == null) {
            return null;
        }
        return switch (outcome) {
            case RecordedOutcome.Completed ignored -> new Outcome.Completed();
            case RecordedOutcome.Paused paused -> new Outcome.Paused(paused.passedStage());
            case RecordedOutcome.Escalated ignored -> new Outcome.Escalated(escalationOf(record));
            case RecordedOutcome.Aborted aborted ->
                new Outcome.Aborted(new AttemptKey(record.context().taskId(), aborted.failedAt(), 0), aborted.cause());
        };
    }

    /**
     * The escalation of an escalated task. The write that records the outcome records the report in
     * the same commit, so a record without one is broken.
     */
    private static EscalationReport escalationOf(TaskRecord record) {
        EscalationReport escalation = record.lastEscalation();
        if (escalation == null) {
            throw new IllegalStateException("task.json outcome is Escalated but lastEscalation is null for task "
                    + record.context().taskId());
        }
        return escalation;
    }
}
