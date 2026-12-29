package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;

/**
 * A lifecycle event of an existing task run, the input of {@link TaskRun#handle} (design D17 of
 * model-task-run-aggregate). The creation of a task is no event of an existing run, and the
 * receipt of a tracker write and the cleanup are steps of the delivery sequence: none of them is a
 * command. Rounds are recorded by the round writers, not here.
 *
 * <p>Implements FR9, FR14 of model-task-run-aggregate; FR6 of add-signal-transitions.
 */
public sealed interface RunCommand
        permits RunCommand.ReturnWithReply,
                RunCommand.ReturnWithoutReply,
                RunCommand.ArbiterDecided,
                RunCommand.Approve,
                RunCommand.End {

    /**
     * A parked task returned with a human's reply (row 9 of the state table; rows 19 to 23 of
     * add-signal-transitions). It carries the pipeline definition, as {@link Approve} does, so {@link
     * TaskRun#handle} can look up the rule of the reply's signal (design D7 of add-signal-transitions).
     *
     * <p>It carries the whole answer of the one decision builder, not the decision alone: at a gate a
     * reply that meant a signal and gives none must not count as an approval, and only the answer
     * says that the line was there (design D9, D12; rows 21 and 23).
     *
     * @param answer the decision the reply makes, and the line it opened with when the decision does
     *     not carry the line's directive, as {@link DecisionBuilder#answering} built both; never null
     * @param definition the pinned pipeline the stage's rules are read from; never null
     */
    record ReturnWithReply(DecisionBuilder.Answer answer, PipelineDefinition definition) implements RunCommand {}

    /** A parked or aborted task returned with no reply (rows 10, 14 and 15 of the state table). */
    record ReturnWithoutReply() implements RunCommand {}

    /**
     * The arbiter decided a stopped round of a live run (row 7 of the state table; row 17 of
     * add-signal-transitions when the decision gives a signal). It carries the pipeline definition
     * for the rule lookup, as {@link ReturnWithReply} does (design D7 of add-signal-transitions).
     *
     * @param decision the arbiter's decision; never null
     * @param definition the pipeline the run drives, whose stage rules are read; never null
     */
    record ArbiterDecided(Decision decision, PipelineDefinition definition) implements RunCommand {}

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
