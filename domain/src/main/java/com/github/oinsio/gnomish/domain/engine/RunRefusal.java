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
     * A return with a reply while the position is a gate, whatever the outcome says: a gate asks no
     * question, so a reply answers nothing there, the escalation a gate may carry included (the
     * state table's note of 2026-12-19). A bare return at a gate is judged by the outcome. A reply
     * whose signal has a rule for a human at the gate's stage is admitted (row 22 of
     * add-signal-transitions); task 7.5 of that change narrows this refusal to row 23.
     */
    REPLY_AT_GATE
}
