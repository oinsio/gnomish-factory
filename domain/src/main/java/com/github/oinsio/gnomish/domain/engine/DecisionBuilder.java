package com.github.oinsio.gnomish.domain.engine;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * The one builder of a {@link Decision} a resume appends (design D4 as amended 2026-11-21, D8 row
 * "The question a decision answers" of extract-agent-round-runner): both resume paths — {@code
 * take}'s tracker reply and {@code run}'s {@code --decision} — call it, so the stage a decision is
 * scoped to and the question it records are decided once.
 *
 * <p>The question comes from the consumed outcome's report, as the caller read it from the
 * registered commit through the parse the resume already uses — never from a report a later write
 * carried forward. Only a {@link EscalationReport.DecisionNeeded} records one; it lands in the
 * decision commit together with the reply, so no commit holds a reply without its question (D9).
 *
 * <p>A decided arbiter consult is its third caller, through {@link #consulted} (design D7 of
 * add-decision-arbiter).
 *
 * <p>Implements FR9, NFR-R2 of extract-agent-round-runner; FR5 of add-decision-arbiter.
 */
public final class DecisionBuilder {

    /** What separates a consult's chosen option from its rationale in the decision's body. */
    static final String RATIONALE = "\n\nRationale: ";

    private DecisionBuilder() {}

    /**
     * Builds the decision that consumes a recorded outcome.
     *
     * @param position the parked state's position: its stage scopes the decision — at a gate the
     *     stage that passed, none past the pipeline's end
     * @param consumed the report of the escalated outcome the decision consumes, or {@code null}
     *     when the consumed outcome carries none
     * @param reply the human's reply, carried verbatim; never blank
     * @param author who replied ({@code tracker} on the {@code take} path, {@code operator} on {@code
     *     run})
     * @param time the instant the caller read from its own time source
     * @return the decision, recording the request it answers when {@code consumed} is one
     */
    public static Decision answering(
            Position position, @Nullable EscalationReport consumed, String reply, String author, Instant time) {
        String stage =
                switch (position) {
                    case Position.AtStage(String name) -> name;
                    // FR1 of make-checkpoint-gate-durable: a gate names the stage that passed.
                    case Position.AwaitingApproval(String gate) -> gate;
                    case Position.PipelineEnd() -> null;
                };
        // A consult history is the escalation's, never the request's (FR6 of add-decision-arbiter).
        EscalationReport.@Nullable DecisionNeeded answers = consumed instanceof EscalationReport.DecisionNeeded asked
                ? new EscalationReport.DecisionNeeded(asked.question(), asked.options())
                : null;
        return new Decision(reply, stage, author, time, answers);
    }

    /**
     * Builds the decision a decided arbiter consult made (design D4, D7 of add-decision-arbiter): its
     * body is the request's own option text the consult chose, with the consult's rationale beneath it
     * when it gave one — the text later rounds are briefed with, through the console exit the consult's
     * choice was compared in; it answers {@code request} and is authored by the consult executor's
     * registry name, never the word "arbiter". Scope and supersede are added by task 5.1.
     *
     * @param stage the stage whose round asked; never blank
     * @param request the request the consult answered; never null
     * @param decided the consult's decided outcome; never null
     * @param author the registry name of the executor that answered the consult; never blank
     * @param time the instant the caller read from its own time source; never null
     * @return the decision, recording the request it answers
     */
    public static Decision consulted(
            String stage,
            EscalationReport.DecisionNeeded request,
            ConsultOutcome.Decided decided,
            String author,
            Instant time) {
        var rationale = decided.rationale();
        String body = rationale == null || rationale.isBlank()
                ? decided.chosen().forConsole()
                : decided.chosen().forConsole() + RATIONALE + rationale.forConsole();
        return new Decision(
                body, stage, author, time, new EscalationReport.DecisionNeeded(request.question(), request.options()));
    }
}
