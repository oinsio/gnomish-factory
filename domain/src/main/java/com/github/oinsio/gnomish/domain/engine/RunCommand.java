package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;

/**
 * A lifecycle event of an existing task run, the input of {@link TaskRun#handle} (design D17 of
 * model-task-run-aggregate). The creation of a task is no event of an existing run, and the
 * receipt of a tracker write and the cleanup are steps of the delivery sequence: none of them is a
 * command. Rounds are recorded by the round writers, not here.
 *
 * <p>Implements FR9, FR14 of model-task-run-aggregate.
 */
public sealed interface RunCommand
        permits RunCommand.ReturnWithReply,
                RunCommand.ReturnWithoutReply,
                RunCommand.ArbiterDecided,
                RunCommand.Approve,
                RunCommand.End {

    /**
     * A parked task returned with a human's reply (row 9 of the state table).
     *
     * @param decision the reply, recorded as a decision; never null
     */
    record ReturnWithReply(Decision decision) implements RunCommand {}

    /** A parked or aborted task returned with no reply (rows 10, 14 and 15 of the state table). */
    record ReturnWithoutReply() implements RunCommand {}

    /**
     * The arbiter decided a stopped round of a live run (row 7 of the state table).
     *
     * @param decision the arbiter's decision; never null
     */
    record ArbiterDecided(Decision decision) implements RunCommand {}

    /**
     * A human approved a gate (row 11 of the state table).
     *
     * @param gate the gate the approval opens; never null
     * @param definition the pinned pipeline the gate's stage is resolved against; never null
     */
    record Approve(Position.AwaitingApproval gate, PipelineDefinition definition) implements RunCommand {}

    /**
     * A run ended with an outcome: an escalation, a pause at a gate, a completion or an abort (rows
     * 6, 8, 12 and 13 of the state table, and the completed and paused outcomes).
     *
     * @param outcome the recorded form of the outcome; never null
     * @param trackerWrite whether a tracker write follows the record; never null
     */
    record End(RecordedOutcome outcome, TrackerWrite trackerWrite) implements RunCommand {}
}
