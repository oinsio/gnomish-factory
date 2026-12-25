package com.github.oinsio.gnomish.app.port.tracker;

/**
 * Why the tracker shows a task as awaiting a human ({@link TrackerTaskState.AwaitingHuman}), the
 * glossary's park reason: {@link #ESCALATION} when the task itself stopped (a spent attempt limit,
 * a question, a spent budget); {@link #CHECKPOINT} at a {@code manual} gate; {@link #INFRA} when
 * the environment or the pipeline needs a fix ({@code CannotVerify}, {@code CannotExecute}, {@code
 * PipelineMismatch} escalation kinds, or the K-abort fuse). The reason decides whether {@code take}
 * reads a reply on the return: it does for an {@code ESCALATION} park, and a returned {@code
 * CHECKPOINT} or {@code INFRA} park continues on the return alone (design D3).
 *
 * <p>The reason does not say whether a reply is required: only a question requires one, and a
 * returned {@code ESCALATION} park of any other kind continues with no reply (design D8, D16 of
 * model-task-run-aggregate).
 *
 * <p>Implements FR2 of add-tracker-port; FR10, FR12 of model-task-run-aggregate.
 */
public enum ParkReason {
    /** The task itself stopped: a spent attempt limit, a question or a spent budget. */
    ESCALATION,
    /** A {@code manual} pipeline checkpoint paused the run. */
    CHECKPOINT,
    /** An environment or pipeline problem needs a human fix, no decision text. */
    INFRA
}
