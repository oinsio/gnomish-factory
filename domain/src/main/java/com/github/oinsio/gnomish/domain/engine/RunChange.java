package com.github.oinsio.gnomish.domain.engine;

/**
 * What a lifecycle event changes in a task run: the one answer of {@link TaskRun#handle} (design
 * D17 of model-task-run-aggregate). A writer lands an {@link Applied} run, lands nothing for {@link
 * Unchanged} and {@link Refused}, a {@link StillAsked} return puts the question again, and a {@link
 * Mismatched} act at a gate leaves the task to be parked as the mismatch.
 *
 * <p>Implements FR9, FR14 of model-task-run-aggregate; FR7, FR15 of add-signal-transitions.
 */
public sealed interface RunChange
        permits RunChange.Applied, RunChange.Unchanged, RunChange.StillAsked, RunChange.Mismatched, RunChange.Refused {

    /**
     * The event is applied.
     *
     * @param run the run after the event; never null
     */
    record Applied(TaskRun run) implements RunChange {}

    /**
     * An outcome the run already records, with the same mark and last escalation: nothing changes.
     *
     * @param run the run as it is; never null
     */
    record Unchanged(TaskRun run) implements RunChange {}

    /**
     * A bare return of an escalation a human must answer: the question is still open and the run
     * names no new state (row 15 of the state table). The report is one {@link
     * TaskRun#replyRequired} answers yes for: a {@link EscalationReport.DecisionNeeded} or a {@link
     * EscalationReport.TransitionStopped} (design D11 of add-signal-transitions).
     *
     * @param asking the escalation that asks; never null
     */
    record StillAsked(EscalationReport asking) implements RunChange {}

    /**
     * A human's act at a gate the law cannot open any more: the rule of the gate's pending signal is
     * gone, or the gate's stage is (design D25 of add-signal-transitions). Nothing changes and a reply
     * is not recorded. The engine, handed the run as it stands, ends it as the same mismatch.
     *
     * @param mismatch what the law no longer holds, as {@link RecordedRuleCheck} judged it; never null
     */
    record Mismatched(EscalationReport.PipelineMismatch mismatch) implements RunChange {}

    /**
     * The run refuses the event and nothing changes.
     *
     * @param refusal why; never null
     */
    record Refused(RunRefusal refusal) implements RunChange {}
}
