package com.github.oinsio.gnomish.domain.engine;

/**
 * Why {@link TaskRun#handle} refused a lifecycle event: the answer {@link RunChange.Refused}
 * carries, so the writer that maps it to its exception names what the tip records (design D17 of
 * model-task-run-aggregate). A refused event changes nothing.
 *
 * <p>Implements FR9, FR14, G5 of model-task-run-aggregate.
 */
public enum RunRefusal {

    /** A return of a run that records no outcome: there is nothing for the return to consume. */
    NO_OUTCOME,

    /** An approval of a gate the run is not at: its position is another gate, a stage or the end. */
    NOT_AT_GATE,

    /**
     * A return the recorded outcome does not admit because it is no escalation: a reply on an
     * aborted, paused or completed run away from a gate, or a bare return of a pause at its gate or of a completed
     * run. A bare return of an abort, or of a pause recorded at a position that is no gate, is
     * admitted (row 14 of the state table).
     */
    NOT_AN_ESCALATION,

    /** An arbiter's decision while an outcome is recorded: a decision of a live round needs a live run. */
    OUTCOME_RECORDED,

    /**
     * A reply at a gate whose first line begins with the word {@code signal} and gives no signal a
     * rule of the gate's stage takes from a human, whatever the outcome says (row 23 of
     * add-signal-transitions' state table). Reading it as an approval would send the task forward
     * when the human meant to send it elsewhere, so the gate stays closed and nothing is recorded.
     * Every other reply at a gate is admitted: it approves the gate, or its signal moves the task
     * (rows 21 and 22), or it meets a gate the law cannot open ({@link RunChange.Mismatched}).
     */
    REPLY_AT_GATE
}
