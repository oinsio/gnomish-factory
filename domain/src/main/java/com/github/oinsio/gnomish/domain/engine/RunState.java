package com.github.oinsio.gnomish.domain.engine;

/**
 * Where a readable task run stands, as {@link TaskRun#runState} answers it (design D19 of
 * model-task-run-aggregate; glossary "Run state"). Sealed, so every reader switches without a
 * default branch and a new state fails the build until each reader names it.
 *
 * <p>The first three values are the state "at stage S" of the task run's state table, told apart by
 * the visit record and the rounds. Each run state is declared here once: a branch shape names a
 * readable run by carrying one of these, never by a name of its own.
 *
 * <p>Implements FR15, FR16, G8 of model-task-run-aggregate.
 */
public sealed interface RunState {

    /** No outcome, no round recorded, and no decision opened the current visit. */
    record Created() implements RunState {}

    /** No outcome, and at least one round recorded, of the current visit or of the visit it closed. */
    record InProgress() implements RunState {}

    /** No outcome, no round recorded, and a decision opened the current visit. */
    record Answered() implements RunState {}

    /** The position is a gate, whatever the recorded outcome says. */
    record AwaitingApproval() implements RunState {}

    /**
     * An escalation, or a pause at a position that is no gate, is recorded: a human is awaited. The
     * mark of an owed tracker write is a fact of the run, not a state of its own.
     */
    record Parked() implements RunState {}

    /** An abort is recorded at a position that is no gate: a persistence failure stopped the run. */
    record Aborted() implements RunState {}

    /** A completion is recorded and the cleanup is still owed. */
    record CompletedUncleaned() implements RunState {}

    /**
     * This state's name as a diagnosis, a log line or a table cell shows it: the record's own simple
     * name, so the closed set names itself exactly once.
     *
     * @return the state's name, e.g. {@code "Parked"}; never blank
     */
    default String label() {
        return getClass().getSimpleName();
    }
}
