package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import java.util.Optional;

/**
 * Reads from a recorded state that a signal's transition was refused (rows 14 and 18 of
 * add-signal-transitions' state table; design D6, D11). One field says so, {@link
 * TaskState#refusedTransition}: the commit that recorded the signal wrote it, the round's for a signal
 * of the stage and the decision's for a signal of a decision. Nothing is inferred from the rounds or
 * the visit.
 *
 * <p>The one function both paths ask: {@link VerdictTransition} just after the round's commit, {@link
 * DecisionTransition} just after the decision's, and {@link EnginePreflight} at a pickup that finds
 * either commit and no park after it. So the pickup
 * raises the escalation the live path raised. What stops the transition, a spent limit or no progress,
 * is not judged here: it is {@link Advancement#positionOn}'s answer, asked again of the counts the
 * refusal held and the findings it recorded, under the law of the run that asks. A law whose limit was raised in between refuses nothing, as a raised attempt
 * limit no longer stops a stage ({@link TaskState#attemptsExhausted}).
 *
 * <p>Implements FR7, FR9, FR14, NFR-R2 of add-signal-transitions.
 */
final class RefusedTransition {

    private RefusedTransition() {}

    /**
     * The refusal of the transition {@code state} records as not followed.
     *
     * @param definition the pipeline whose rules and limits are read; never null
     * @param state the recorded state; never null
     * @return the refusal, or empty when the state records none, when the task is at no stage, or when
     *     nothing refuses the signal any more
     */
    static Optional<PositionChoice.Refused> recorded(PipelineDefinition definition, TaskState state) {
        if (!(state.position() instanceof Position.AtStage(var stage))) {
            return Optional.empty();
        }
        return state.refusedTransition()
                .map(refused -> Advancement.positionOn(
                        definition,
                        stage,
                        refused.reason().rule().signal(),
                        refused.reason().source(),
                        state.transitions(),
                        refused.findings()))
                .filter(PositionChoice.Refused.class::isInstance)
                .map(PositionChoice.Refused.class::cast);
    }

    /**
     * The rule and the source of the signal {@code state} records as not followed. {@link
     * RecordedRuleCheck} asks whether its rule is still in the law.
     *
     * @param state the recorded state; never null
     * @return the rule and the source, or empty when the state records no refusal
     */
    static Optional<EntryReason> unfollowed(TaskState state) {
        return state.refusedTransition().map(RefusedSignal::reason);
    }
}
